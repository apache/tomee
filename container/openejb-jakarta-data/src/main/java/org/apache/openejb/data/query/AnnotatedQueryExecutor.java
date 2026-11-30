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
import jakarta.data.repository.Param;
import jakarta.data.repository.Query;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class AnnotatedQueryExecutor {

    private static final Pattern FROM_ENTITY =
        Pattern.compile("\\bFROM\\s+[\\w$.]+(?:\\s+(?:AS\\s+)?([\\w$]+))?", Pattern.CASE_INSENSITIVE);

    private static final Set<String> CLAUSE_KEYWORDS = Set.of("WHERE", "ORDER", "GROUP", "HAVING", "JOIN",
        "LEFT", "INNER", "OUTER", "FETCH");

    private AnnotatedQueryExecutor() {
    }

    /**
     * Builds the JPQL string for a @Query-annotated method. Cacheable — depends only on
     * the annotation value and entity class. The first call requires an EntityManager
     * for JDQL field reference qualification; subsequent calls use the cached result.
     */
    public static String buildJpql(final Method method, final Class<?> entityClass, final EntityManager em) {
        final Query queryAnnotation = method.getAnnotation(Query.class);
        return expandJdqlToJpql(queryAnnotation.value(), entityClass, em);
    }

    /**
     * Executes a @Query-annotated method using the given (cached) JPQL string.
     */
    public static Object execute(final EntityManager em, final Method method, final Object[] args,
                                  final String jpql) {
        final jakarta.persistence.Query query = em.createQuery(applySorts(jpql, args));

        // Bind parameters
        if (args != null) {
            final Parameter[] parameters = method.getParameters();
            int ordinal = 1;
            for (int i = 0; i < parameters.length; i++) {
                if (CriteriaQueryBuilder.isSpecialParameter(parameters[i].getType())) {
                    continue;
                }
                final Param param = parameters[i].getAnnotation(Param.class);
                if (param != null) {
                    query.setParameter(param.value(), args[i]);
                } else {
                    query.setParameter(ordinal++, args[i]);
                }
            }
        }

        CriteriaQueryBuilder.applyPagination(query, args);

        return adaptResult(method, query);
    }

    /**
     * Appends the Sort, Order and Sort... parameters of the invocation after the ORDER BY of the query.
     */
    static String applySorts(final String jpql, final Object[] args) {
        final List<Sort<?>> sorts = CriteriaQueryBuilder.dynamicSorts(args);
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
        final Matcher matcher = FROM_ENTITY.matcher(jpql);
        if (!matcher.find() || matcher.group(1) == null) {
            return null;
        }
        final String alias = matcher.group(1);
        return CLAUSE_KEYWORDS.contains(alias.toUpperCase(Locale.ROOT)) ? null : alias;
    }

    @SuppressWarnings("unchecked")
    private static Object adaptResult(final Method method, final jakarta.persistence.Query query) {
        final Class<?> returnType = method.getReturnType();

        if (returnType.equals(void.class) || returnType.equals(Void.class)) {
            query.executeUpdate();
            return null;
        }

        if (returnType.equals(long.class) || returnType.equals(Long.class)
            || returnType.equals(int.class) || returnType.equals(Integer.class)) {
            return query.getSingleResult();
        }

        if (returnType.equals(boolean.class) || returnType.equals(Boolean.class)) {
            return !query.getResultList().isEmpty();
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

    /**
     * Expands JDQL shorthand to full JPQL.
     * JDQL allows queries starting with FROM, WHERE, or ORDER BY without SELECT.
     * JDQL also allows unqualified field references which need the entity alias prefix.
     */
    static String expandJdqlToJpql(final String jdql, final Class<?> entityClass, final EntityManager em) {
        final String trimmed = jdql.stripLeading();
        final String upper = trimmed.toUpperCase();
        final String entityName = entityClass.getSimpleName();
        boolean expanded = false;
        String result;

        if (upper.startsWith("WHERE ") || upper.startsWith("WHERE(")) {
            result = "SELECT e FROM " + entityName + " e " + trimmed;
            expanded = true;
        } else if (upper.startsWith("FROM ")) {
            final String afterFrom = trimmed.substring(5).stripLeading();
            final int spaceIdx = afterFrom.indexOf(' ');
            if (spaceIdx > 0) {
                final String fromEntity = afterFrom.substring(0, spaceIdx);
                final String rest = afterFrom.substring(spaceIdx).stripLeading();
                if (rest.toUpperCase().startsWith("WHERE ")
                    || rest.toUpperCase().startsWith("ORDER ")
                    || rest.toUpperCase().startsWith("GROUP ")
                    || rest.toUpperCase().startsWith("HAVING ")) {
                    result = "SELECT e FROM " + fromEntity + " e " + rest;
                    expanded = true;
                } else {
                    result = "SELECT e " + trimmed;
                    expanded = false;
                }
            } else {
                result = "SELECT e " + trimmed;
                expanded = false;
            }
        } else if (upper.startsWith("ORDER BY ")) {
            result = "SELECT e FROM " + entityName + " e " + trimmed;
            expanded = true;
        } else {
            result = jdql;
        }

        // For JDQL-expanded queries, qualify unqualified field references with the entity alias "e."
        if (expanded && em != null) {
            result = qualifyFieldReferences(result, entityClass, em);
        }

        return result;
    }

    /**
     * Qualifies unqualified field references in JPQL with the entity alias "e.".
     * Uses JPA metamodel to discover entity attribute names.
     */
    private static String qualifyFieldReferences(final String jpql, final Class<?> entityClass, final EntityManager em) {
        final Set<String> fieldNames = new HashSet<>();
        try {
            final EntityType<?> entityType = em.getMetamodel().entity(entityClass);
            entityType.getAttributes().forEach(attr -> fieldNames.add(attr.getName()));
        } catch (final Exception e) {
            return jpql;
        }

        if (fieldNames.isEmpty()) {
            return jpql;
        }

        String result = jpql;
        for (final String field : fieldNames) {
            final Pattern pattern = Pattern.compile("(?<![.\\w])" + Pattern.quote(field) + "(?![\\w])");
            final Matcher matcher = pattern.matcher(result);
            final StringBuilder sb = new StringBuilder();
            while (matcher.find()) {
                final int start = matcher.start();
                if (start > 0 && result.charAt(start - 1) == '.') {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(field));
                } else {
                    matcher.appendReplacement(sb, "e." + Matcher.quoteReplacement(field));
                }
            }
            matcher.appendTail(sb);
            result = sb.toString();
        }

        return result;
    }
}
