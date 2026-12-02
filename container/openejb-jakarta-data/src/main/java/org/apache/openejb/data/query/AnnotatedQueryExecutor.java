/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.openejb.data.query;

import jakarta.data.Sort;
import jakarta.data.exceptions.MappingException;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.data.page.impl.PageRecord;
import jakarta.data.repository.Param;
import jakarta.data.repository.Query;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

public final class AnnotatedQueryExecutor {

    private AnnotatedQueryExecutor() {
    }

    /**
     * Builds the JPQL string for a @Query-annotated method. Cacheable — depends only on
     * the annotation value and entity class. The first call requires an EntityManager
     * to resolve the entity names and attributes of the JDQL query; subsequent calls use the cached result.
     *
     * <p>A select statement without a from clause queries the entity the method returns, or the primary
     * entity of the repository if the method does not return an entity.</p>
     */
    public static String buildJpql(final Method method, final Class<?> entityClass, final EntityManager em) {
        final Query queryAnnotation = method.getAnnotation(Query.class);
        final Map<String, Set<String>> attributesByEntity = new HashMap<>();
        final Map<Class<?>, String> entityNames = new HashMap<>();
        if (em != null) {
            try {
                for (final EntityType<?> entityType : em.getMetamodel().getEntities()) {
                    final Set<String> attributes = new HashSet<>();
                    entityType.getAttributes().forEach(attribute -> attributes.add(attribute.getName()));
                    attributesByEntity.put(entityType.getName(), attributes);
                    entityNames.put(entityType.getJavaType(), entityType.getName());
                }
            } catch (final RuntimeException e) {
                // no metamodel, attribute references are left unqualified
            }
        }

        final Class<?> resultClass = resultClass(method);
        final String entityName = resultClass != null && entityNames.containsKey(resultClass)
            ? entityNames.get(resultClass)
            : entityNames.getOrDefault(entityClass, entityClass.getSimpleName());
        return JdqlTranslator.toJpql(queryAnnotation.value(), entityName,
            name -> attributesByEntity.getOrDefault(name, Set.of()));
    }

    /**
     * Returns the class of the results of a method: the component type of an array, the type argument
     * of a {@code List}, {@code Optional}, {@code Page} or {@code Stream}, or the return type itself.
     */
    static Class<?> resultClass(final Method method) {
        final Type type = method.getGenericReturnType();
        if (type instanceof Class<?> clazz) {
            return clazz.isArray() ? clazz.getComponentType() : clazz;
        }
        if (type instanceof ParameterizedType parameterized
            && parameterized.getActualTypeArguments().length == 1
            && parameterized.getActualTypeArguments()[0] instanceof Class<?> argument) {
            return argument;
        }
        return null;
    }

    /**
     * Executes a @Query-annotated method using the given (cached) JPQL string.
     */
    public static Object execute(final EntityManager em, final Method method, final Object[] args,
                                  final String jpql, final Class<?> entityClass) {
        final Class<?> returnType = method.getReturnType();
        if (JdqlTranslator.isUpdateOrDelete(jpql)) {
            final jakarta.persistence.Query query =
                em.createQuery(JdqlTranslator.compactOrdinals(applySorts(jpql, method, args)));
            bindParameters(query, method, args, jpql);
            return updateCount(returnType, query.executeUpdate());
        }

        if (CursoredPage.class.isAssignableFrom(returnType)) {
            return executeCursored(em, method, args, jpql, entityClass);
        }

        final jakarta.persistence.Query query =
            em.createQuery(JdqlTranslator.compactOrdinals(applySorts(jpql, method, args)));
        bindParameters(query, method, args, jpql);
        CriteriaQueryBuilder.applyPagination(query, args);

        if (Page.class.isAssignableFrom(returnType)) {
            final PageRequest pageRequest = pageRequest(args);
            final List<?> content = query.getResultList();
            long total = -1;
            if (pageRequest.requestTotal()) {
                final String countJpql = JdqlTranslator.countQuery(jpql);
                final jakarta.persistence.Query countQuery =
                    em.createQuery(JdqlTranslator.compactOrdinals(countJpql));
                bindParameters(countQuery, method, args, countJpql);
                total = ((Number) countQuery.getSingleResult()).longValue();
            }
            return new PageRecord<>(pageRequest, content, total);
        }

        return adaptResult(method, query);
    }

    /**
     * Executes a @Query method that returns a {@link CursoredPage}. The query must end with its where clause, to
     * which the condition of the cursor is added; the sort criteria come from the {@code @OrderBy} annotations
     * of the method followed by its Sort, Order and Sort... parameters.
     */
    private static Object executeCursored(final EntityManager em, final Method method, final Object[] args,
                                          final String jpql, final Class<?> entityClass) {
        final Class<?> resultClass = resultClass(method);
        final String countJpql;
        try {
            countJpql = JdqlTranslator.compactOrdinals(JdqlTranslator.countQuery(jpql));
        } catch (final UnsupportedOperationException e) {
            throw new UnsupportedOperationException("Cursor-based pagination requires the @Query of "
                + method.getDeclaringClass().getName() + "." + method.getName() + " to select entities", e);
        }
        // the key values of the cursor come after the (compacted) ordinal parameters of the query
        final int ordinals = JdqlTranslator.ordinalParameters(jpql).size();
        final int firstOrdinal = JdqlTranslator.namedParameters(jpql).isEmpty() && ordinals > 0 ? ordinals + 1 : 0;
        return CursoredPageExecutor.execute(em, new CursoredPageExecutor.CursorQuery(
            resultClass != null ? resultClass : entityClass, JdqlTranslator.compactOrdinals(jpql), entityAlias(jpql),
            CursoredPageExecutor.combine(CursoredPageExecutor.orderBySorts(method), args), countJpql, firstOrdinal,
            query -> bindParameters(query, method, args, jpql)), args);
    }

    /**
     * Binds the arguments of the invocation to the parameters of the query. A method parameter binds to the
     * named parameter of its {@link Param} annotation, or, if the query has named parameters, to the named
     * parameter of the same name, which requires compilation with {@code -parameters}. Otherwise it binds
     * to the ordinal parameter of its position in the parameter list of the method: the first parameter of the
     * method binds to {@code ?1}, as the Query javadoc says, even when a Sort, Order, Limit or PageRequest
     * parameter comes before it. As JPA providers require the ordinal parameters of a query to be numbered
     * from {@code 1} without gaps, the query is created from {@link JdqlTranslator#compactOrdinals}, so the
     * argument for {@code ?n} binds to the rank of {@code n} among the ordinal parameters of the query.
     *
     * @param jpql the query as written, before its ordinal parameters are compacted
     */
    private static void bindParameters(final jakarta.persistence.Query query, final Method method,
                                       final Object[] args, final String jpql) {
        if (args == null) {
            return;
        }
        final Set<String> named = JdqlTranslator.namedParameters(jpql);
        final List<Integer> ordinals = named.isEmpty()
            ? JdqlTranslator.ordinalParameters(jpql).stream().sorted().toList()
            : List.of();
        final Parameter[] parameters = method.getParameters();
        for (int i = 0; i < parameters.length; i++) {
            if (CriteriaQueryBuilder.isSpecialParameter(parameters[i].getType())) {
                continue;
            }
            final Param param = parameters[i].getAnnotation(Param.class);
            if (param != null) {
                if (named.contains(param.value())) {
                    query.setParameter(param.value(), args[i]);
                }
            } else if (!named.isEmpty()) {
                if (!parameters[i].isNamePresent()) {
                    throw new UnsupportedOperationException("The parameter " + (i + 1) + " of the @Query method "
                        + method.getDeclaringClass().getName() + "." + method.getName()
                        + " needs a @Param annotation, or the repository must be compiled with -parameters");
                }
                if (named.contains(parameters[i].getName())) {
                    query.setParameter(parameters[i].getName(), args[i]);
                }
            } else if (ordinals.contains(i + 1)) {
                query.setParameter(ordinals.indexOf(i + 1) + 1, args[i]);
            }
        }
    }

    /**
     * Converts the number of entities an update or delete statement affected to the return type of the method.
     */
    static Object updateCount(final Class<?> returnType, final int count) {
        if (returnType.equals(void.class) || returnType.equals(Void.class)) {
            return null;
        }
        if (returnType.equals(int.class) || returnType.equals(Integer.class)) {
            return count;
        }
        if (returnType.equals(long.class) || returnType.equals(Long.class)) {
            return (long) count;
        }
        if (returnType.equals(boolean.class) || returnType.equals(Boolean.class)) {
            return count > 0;
        }
        throw new UnsupportedOperationException("The return type of an update or delete @Query method must be "
            + "void, int or long, not " + returnType.getName());
    }

    private static PageRequest pageRequest(final Object[] args) {
        if (args != null) {
            for (final Object arg : args) {
                if (arg instanceof PageRequest pageRequest) {
                    return pageRequest;
                }
            }
        }
        return PageRequest.ofPage(1);
    }

    /**
     * Appends the sort criteria of the {@code @OrderBy} annotations of the method, followed by the Sort, Order and
     * Sort... parameters of the invocation, after the ORDER BY of the query.
     *
     * @throws UnsupportedOperationException if the method has {@code @OrderBy} annotations and the query has an
     *                                       ORDER BY clause, which the OrderBy javadoc does not allow
     */
    static String applySorts(final String jpql, final Method method, final Object[] args) {
        final List<Sort<?>> orderBy = CursoredPageExecutor.orderBySorts(method);
        if (!orderBy.isEmpty() && CriteriaQueryBuilder.hasOrderBy(jpql)) {
            throw new UnsupportedOperationException("The @Query method " + method.getDeclaringClass().getName() + "."
                + method.getName() + " must not have @OrderBy annotations because its query has an ORDER BY clause");
        }
        final List<Sort<?>> sorts = CursoredPageExecutor.combine(orderBy, args);
        if (sorts.isEmpty()) {
            return jpql;
        }
        final String upper = jpql.stripLeading().toUpperCase(Locale.ROOT);
        if (upper.startsWith("UPDATE") || upper.startsWith("DELETE")) {
            throw new UnsupportedOperationException("Sort criteria cannot be applied to the update or delete query "
                + jpql);
        }
        return CriteriaQueryBuilder.appendSorts(jpql, entityAlias(jpql), sorts);
    }

    /**
     * Returns the identification variable of the entity of the (first) FROM clause, or {@code null}
     * when the entity has none, in which case sort properties are left unqualified.
     */
    static String entityAlias(final String jpql) {
        return JdqlTranslator.entityAlias(jpql);
    }

    @SuppressWarnings("unchecked")
    private static Object adaptResult(final Method method, final jakarta.persistence.Query query) {
        final Class<?> returnType = method.getReturnType();

        if (returnType.equals(void.class) || returnType.equals(Void.class)) {
            query.executeUpdate();
            return null;
        }

        // a single value like any other single result type: the selected value itself, never whether a row exists
        if (returnType.equals(long.class) || returnType.equals(Long.class)
            || returnType.equals(int.class) || returnType.equals(Integer.class)
            || returnType.equals(boolean.class) || returnType.equals(Boolean.class)) {
            final Object value = ResultAdapter.singleResult(query.getResultList(), method);
            if (value == null && !returnType.isPrimitive()) {
                return null;
            }
            if (value instanceof Number number && (returnType.equals(long.class) || returnType.equals(Long.class))) {
                return number.longValue();
            }
            if (value instanceof Number number && (returnType.equals(int.class) || returnType.equals(Integer.class))) {
                return number.intValue();
            }
            if (value instanceof Boolean && (returnType.equals(boolean.class) || returnType.equals(Boolean.class))) {
                return value;
            }
            throw new MappingException("The result " + value + " of repository method " + method.getName()
                + " cannot be returned as " + returnType);
        }

        if (List.class.isAssignableFrom(returnType) || Collection.class.isAssignableFrom(returnType)) {
            return query.getResultList();
        }

        if (Stream.class.isAssignableFrom(returnType)) {
            return query.getResultList().stream();
        }

        if (Optional.class.isAssignableFrom(returnType)) {
            return ResultAdapter.optionalResult(query.getResultList(), method);
        }

        if (returnType.isArray()) {
            return ResultAdapter.toArray(query.getResultList(), returnType.getComponentType());
        }

        // Single result
        return ResultAdapter.singleResult(query.getResultList(), method);
    }
}
