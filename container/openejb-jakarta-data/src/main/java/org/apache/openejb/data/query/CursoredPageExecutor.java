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

import jakarta.data.Direction;
import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.PageRequest;
import jakarta.data.page.impl.CursoredPageRecord;
import jakarta.data.repository.OrderBy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.SingularAttribute;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Executes the queries of repository methods that return a {@link CursoredPage}.
 *
 * <p>The results are sorted by the combined sort criteria of the method: the static sort criteria
 * (an OrderBy in the method name or {@link OrderBy} annotations) followed by the {@link Sort},
 * {@link jakarta.data.Order} and {@code Sort...} parameters. Without any sort criteria the results
 * are sorted by the identifier of the entity. The sort criteria must form a unique key, the values
 * of which make up the {@link PageRequest.Cursor cursor} of each result.</p>
 *
 * <p>A page request in {@link PageRequest.Mode#OFFSET OFFSET} mode, which is how the first page is
 * usually requested, starts at the offset of its page. A page request relative to a cursor restricts
 * the query to the results after ({@link PageRequest.Mode#CURSOR_NEXT CURSOR_NEXT}) or before
 * ({@link PageRequest.Mode#CURSOR_PREVIOUS CURSOR_PREVIOUS}) the key of the cursor, by the
 * lexicographic comparison {@code (k1 > ?1) OR (k1 = ?1 AND k2 > ?2) OR ...}, where the comparison of a
 * descending sort is reversed. A page before a cursor is read in reverse order and then turned around,
 * so that its results remain in the order of the sort criteria.</p>
 *
 * <p>A sort key may be {@code null}. Since databases disagree on where they sort {@code null}, the
 * {@code ORDER BY} clause places the {@code null} values of each sort key that can be {@code null} as if they
 * were greater than any other value (last in an ascending sort, first in a descending sort), and the comparison
 * with the cursor follows that order: a {@code null} key value of the cursor is matched with {@code IS NULL}, and
 * the results after a non-{@code null} key value of an ascending sort include the {@code null} values
 * ({@code (k1 > ?1) OR (k1 IS NULL) OR ...}). Comparing with {@code =}, {@code <} or {@code >} alone would match
 * no row for a {@code null} value and silently skip results. The {@code null} values are placed by sorting on
 * {@code CASE WHEN k1 IS NULL THEN 1 ELSE 0 END} in front of the key rather than with {@code NULLS FIRST} or
 * {@code NULLS LAST}, which some persistence providers pass to databases that do not support them (MySQL,
 * SQL Server).</p>
 *
 * <p>One result more than the size of the page is read to tell whether there is a next page (or, for a
 * page before a cursor, a previous page).</p>
 */
public final class CursoredPageExecutor {

    /**
     * The prefix of the named parameters that hold the values of the cursor.
     */
    static final String CURSOR_PARAMETER = "cursor";

    private CursoredPageExecutor() {
    }

    /**
     * Binds the parameters of the query of a repository method, other than the values of a cursor.
     */
    @FunctionalInterface
    public interface ParameterBinder {

        /**
         * @param query the query to bind the parameters of
         */
        void bind(jakarta.persistence.Query query);
    }

    /**
     * The query of a repository method that returns a {@link CursoredPage}.
     *
     * @param entityClass   the entity the query selects
     * @param jpql          the select statement without an ORDER BY clause
     * @param alias         the identification variable of the entity, or {@code null} to leave the attribute
     *                      references of the sort criteria unqualified
     * @param sorts         the combined sort criteria, static sort criteria first
     * @param countJpql     the query that counts all results, or {@code null} if the total is unknown
     * @param firstOrdinal  {@code 0} to bind the values of the cursor to named parameters, otherwise the
     *                      position of the first ordinal parameter for them (for a query with ordinal parameters)
     * @param binder        binds the other parameters of the query and of the count query
     */
    public record CursorQuery(Class<?> entityClass, String jpql, String alias, List<Sort<?>> sorts,
                              String countJpql, int firstOrdinal, ParameterBinder binder) {
    }

    /**
     * Executes the query for the page that the {@link PageRequest} parameter of the invocation requests.
     *
     * @throws IllegalArgumentException if the invocation has no page request or the cursor does not have a
     *                                  value for each sort criterion
     */
    public static CursoredPage<Object> execute(final EntityManager em, final CursorQuery cursorQuery,
                                               final Object[] args) {
        final PageRequest pageRequest = pageRequest(args);
        final List<Sort<?>> sorts = cursorQuery.sorts().isEmpty()
            ? List.of(Sort.asc(idAttribute(em, cursorQuery.entityClass())))
            : cursorQuery.sorts();
        final PageRequest.Mode mode = pageRequest.mode();
        final boolean before = mode == PageRequest.Mode.CURSOR_PREVIOUS;

        // the sort criteria and the condition of the cursor need a query that ends with its where clause
        String jpql = JdqlTranslator.restrict(cursorQuery.jpql(), null);
        final List<Boolean> nullable = new ArrayList<>(sorts.size());
        for (final Sort<?> sort : sorts) {
            nullable.add(nullable(em, cursorQuery.entityClass(), sort.property()));
        }
        List<Object> keyValues = List.of();
        boolean matches = true;
        if (mode != PageRequest.Mode.OFFSET) {
            final PageRequest.Cursor cursor = pageRequest.cursor()
                .orElseThrow(() -> new IllegalArgumentException("The page request " + pageRequest + " has no cursor"));
            if (cursor.size() != sorts.size()) {
                throw new IllegalArgumentException("The cursor " + cursor + " has " + cursor.size()
                    + " values, but the query has " + sorts.size() + " sort criteria " + sorts);
            }
            final List<Object> values = keyValues(em, cursorQuery.entityClass(), sorts, cursor);
            final String condition = keysetCondition(cursorQuery.alias(), sorts, nullable, values, before,
                cursorQuery.firstOrdinal());
            if (condition == null) {
                // nothing sorts after a null key value of an ascending sort (or before one of a descending sort)
                matches = false;
            } else {
                jpql = JdqlTranslator.restrict(jpql, condition);
            }
            // null values are compared with IS NULL rather than bound to a parameter
            keyValues = values.stream().filter(Objects::nonNull).toList();
        }
        jpql = appendSorts(jpql, cursorQuery.alias(), before ? reverse(sorts) : sorts, nullable);

        final List<Object> results;
        final jakarta.persistence.Query query = matches ? em.createQuery(jpql) : null;
        if (matches) {
            cursorQuery.binder().bind(query);
            for (int i = 0; i < keyValues.size(); i++) {
                if (cursorQuery.firstOrdinal() > 0) {
                    query.setParameter(cursorQuery.firstOrdinal() + i, keyValues.get(i));
                } else {
                    query.setParameter(CURSOR_PARAMETER + i, keyValues.get(i));
                }
            }
            if (mode == PageRequest.Mode.OFFSET) {
                query.setFirstResult(Math.toIntExact((pageRequest.page() - 1) * pageRequest.size()));
            }
            query.setMaxResults(pageRequest.size() + 1);
            results = new ArrayList<>(query.getResultList());
        } else {
            results = new ArrayList<>();
        }

        final boolean more = results.size() > pageRequest.size();
        final List<Object> content = more ? new ArrayList<>(results.subList(0, pageRequest.size())) : results;
        if (before) {
            Collections.reverse(content);
        }

        final List<PageRequest.Cursor> cursors = new ArrayList<>(content.size());
        for (final Object entity : content) {
            cursors.add(cursor(entity, sorts));
        }

        final long total = total(em, cursorQuery, pageRequest);
        if (content.isEmpty()) {
            return new CursoredPageRecord<>(content, cursors, total, pageRequest, null, null);
        }

        // a page relative to a cursor has results on the other side of the cursor, unless they were removed
        final boolean hasNext = before || more;
        final boolean hasPrevious = before ? more : mode == PageRequest.Mode.CURSOR_NEXT || pageRequest.page() > 1;
        final PageRequest next = hasNext
            ? PageRequest.afterCursor(cursors.get(cursors.size() - 1), pageRequest.page() + 1, pageRequest.size(),
                pageRequest.requestTotal())
            : null;
        final PageRequest previous = hasPrevious
            ? PageRequest.beforeCursor(cursors.get(0), Math.max(1, pageRequest.page() - 1), pageRequest.size(),
                pageRequest.requestTotal())
            : null;
        return new CursoredPageRecord<>(content, cursors, total, pageRequest, next, previous);
    }

    /**
     * Converts the {@link OrderBy} annotations of a method to sort criteria.
     */
    public static List<Sort<?>> orderBySorts(final Method method) {
        final List<Sort<?>> sorts = new ArrayList<>();
        for (final OrderBy orderBy : method.getAnnotationsByType(OrderBy.class)) {
            sorts.add(Sort.of(orderBy.value(), orderBy.descending() ? Direction.DESC : Direction.ASC,
                orderBy.ignoreCase()));
        }
        return sorts;
    }

    /**
     * Returns the sort criteria in front of the dynamic sort criteria of the invocation.
     */
    public static List<Sort<?>> combine(final List<Sort<?>> staticSorts, final Object[] args) {
        final List<Sort<?>> sorts = new ArrayList<>(staticSorts);
        sorts.addAll(CriteriaQueryBuilder.dynamicSorts(args));
        return sorts;
    }

    /**
     * Builds the condition that selects the results after (or, for {@code before}, the results before) the key
     * of a cursor: {@code (k1 > :cursor0) OR (k1 = :cursor0 AND k2 > :cursor1) OR ...}, with {@code <} for a
     * descending sort criterion (and the other way around before the cursor).
     *
     * <p>The condition follows the order in which {@link #appendSorts} places {@code null} values, as if they
     * were greater than any other value. A {@code null} value of the cursor is compared with {@code IS NULL}
     * or {@code IS NOT NULL} and gets no parameter, so the parameters are numbered over the values that are not
     * {@code null} only. After a value of a sort key that can be {@code null}, an ascending comparison also
     * matches the {@code null} values: {@code (k1 > :cursor0) OR (k1 IS NULL) OR ...}.</p>
     *
     * @param nullable whether the value of each sort key can be {@code null}
     * @param values   the values of the cursor
     * @return the condition, or {@code null} if no result can follow the cursor
     */
    static String keysetCondition(final String alias, final List<Sort<?>> sorts, final List<Boolean> nullable,
                                  final List<?> values, final boolean before, final int firstOrdinal) {
        final String[] parameters = new String[sorts.size()];
        int next = 0;
        for (int i = 0; i < sorts.size(); i++) {
            if (values.get(i) != null) {
                parameters[i] = parameter(firstOrdinal, next++);
            }
        }

        final StringBuilder condition = new StringBuilder();
        for (int i = 0; i < sorts.size(); i++) {
            final Sort<?> sort = sorts.get(i);
            final String path = path(alias, sort);
            final String nullPath = nullPath(alias, sort);
            // the direction in which the query reads the results
            final boolean ascending = sort.isAscending() != before;
            final List<String> comparisons = new ArrayList<>(2);
            if (parameters[i] == null) {
                if (ascending) {
                    // null is the greatest value, nothing follows it in this key
                    continue;
                }
                comparisons.add(nullPath + " IS NOT NULL");
            } else if (ascending) {
                comparisons.add(path + " > " + parameters[i]);
                if (nullable.get(i)) {
                    comparisons.add(nullPath + " IS NULL");
                }
            } else {
                comparisons.add(path + " < " + parameters[i]);
            }

            final StringBuilder equalities = new StringBuilder();
            for (int j = 0; j < i; j++) {
                equalities.append(parameters[j] == null
                        ? nullPath(alias, sorts.get(j)) + " IS NULL"
                        : path(alias, sorts.get(j)) + " = " + parameters[j])
                    .append(" AND ");
            }
            for (final String comparison : comparisons) {
                if (condition.length() > 0) {
                    condition.append(" OR ");
                }
                condition.append('(').append(equalities).append(comparison).append(')');
            }
        }
        return condition.length() == 0 ? null : condition.toString();
    }

    /**
     * Appends the sort criteria as the {@code ORDER BY} clause, each sort key that can be {@code null} preceded by
     * {@code CASE WHEN key IS NULL THEN 1 ELSE 0 END} in the same direction, so that every database sorts
     * {@code null} last in an ascending and first in a descending sort, where {@link #keysetCondition} expects it.
     * Unlike {@code NULLS LAST} and {@code NULLS FIRST}, a CASE expression is plain SQL that databases support.
     */
    static String appendSorts(final String jpql, final String alias, final List<Sort<?>> sorts,
                              final List<Boolean> nullable) {
        if (sorts.isEmpty()) {
            return jpql;
        }
        final StringBuilder result = new StringBuilder(jpql.stripTrailing());
        result.append(CriteriaQueryBuilder.hasOrderBy(jpql) ? ", " : " ORDER BY ");
        for (int i = 0; i < sorts.size(); i++) {
            final Sort<?> sort = sorts.get(i);
            if (i > 0) {
                result.append(", ");
            }
            if (nullable.get(i)) {
                result.append("CASE WHEN ").append(nullPath(alias, sort)).append(" IS NULL THEN 1 ELSE 0 END")
                    .append(sort.isAscending() ? " ASC, " : " DESC, ");
            }
            CriteriaQueryBuilder.appendSortExpression(result, alias, sort.property(), sort.ignoreCase(),
                sort.isAscending());
        }
        return result.toString();
    }

    private static String path(final String alias, final Sort<?> sort) {
        final StringBuilder path = new StringBuilder();
        CriteriaQueryBuilder.appendSortExpression(path, alias, sort.property(), sort.ignoreCase(), true);
        // drop the direction appendSortExpression adds
        return path.substring(0, path.length() - " ASC".length());
    }

    /**
     * The attribute path of a sort criterion without {@code LOWER}: JPQL only tests a path or a parameter with
     * {@code IS NULL}, and {@code LOWER} of a value is {@code null} exactly when the value is.
     */
    private static String nullPath(final String alias, final Sort<?> sort) {
        final String property = CriteriaQueryBuilder.validateSortProperty(sort.property());
        return alias == null || alias.isEmpty() ? property : alias + "." + property;
    }

    private static String parameter(final int firstOrdinal, final int index) {
        return firstOrdinal > 0 ? "?" + (firstOrdinal + index) : ":" + CURSOR_PARAMETER + index;
    }

    private static List<Sort<?>> reverse(final List<Sort<?>> sorts) {
        final List<Sort<?>> reversed = new ArrayList<>(sorts.size());
        for (final Sort<?> sort : sorts) {
            reversed.add(Sort.of(sort.property(), sort.isAscending() ? Direction.DESC : Direction.ASC,
                sort.ignoreCase()));
        }
        return reversed;
    }

    private static long total(final EntityManager em, final CursorQuery cursorQuery, final PageRequest pageRequest) {
        if (!pageRequest.requestTotal() || cursorQuery.countJpql() == null) {
            return -1;
        }
        final jakarta.persistence.Query count = em.createQuery(cursorQuery.countJpql());
        cursorQuery.binder().bind(count);
        return ((Number) count.getSingleResult()).longValue();
    }

    private static PageRequest pageRequest(final Object[] args) {
        if (args != null) {
            for (final Object arg : args) {
                if (arg instanceof PageRequest pageRequest) {
                    return pageRequest;
                }
            }
        }
        throw new IllegalArgumentException("A repository method that returns a CursoredPage requires a PageRequest");
    }

    /**
     * The values of a cursor, converted to the types of the attributes they are compared with, and in
     * lower case for a sort criterion that ignores case.
     */
    private static List<Object> keyValues(final EntityManager em, final Class<?> entityClass,
                                          final List<Sort<?>> sorts, final PageRequest.Cursor cursor) {
        final List<Object> values = new ArrayList<>(sorts.size());
        for (int i = 0; i < sorts.size(); i++) {
            Object value = cursor.get(i);
            if (sorts.get(i).ignoreCase() && value instanceof String string) {
                value = string.toLowerCase(Locale.ROOT);
            } else {
                value = convert(value, attributeType(em, entityClass, sorts.get(i).property()));
            }
            values.add(value);
        }
        return values;
    }

    /**
     * Whether the value of an attribute path can be {@code null}: unless the metamodel tells that every attribute
     * of the path is an identifier, of a primitive type or not optional.
     */
    static boolean nullable(final EntityManager em, final Class<?> entityClass, final String path) {
        try {
            Class<?> type = entityClass;
            for (final String name : path.split("\\.")) {
                final Attribute<?, ?> attribute = em.getMetamodel().managedType(type).getAttribute(name);
                if (!(attribute instanceof SingularAttribute<?, ?> singular)) {
                    return true;
                }
                if (singular.isOptional() && !singular.isId() && !singular.getJavaType().isPrimitive()) {
                    return true;
                }
                type = singular.getJavaType();
            }
            return false;
        } catch (final RuntimeException e) {
            return true;
        }
    }

    /**
     * The Java type of an attribute path, or {@code null} if the metamodel does not know it.
     */
    private static Class<?> attributeType(final EntityManager em, final Class<?> entityClass, final String path) {
        try {
            Class<?> type = entityClass;
            for (final String name : path.split("\\.")) {
                final ManagedType<?> managedType = em.getMetamodel().managedType(type);
                final Attribute<?, ?> attribute = managedType.getAttribute(name);
                type = attribute.getJavaType();
            }
            return type;
        } catch (final RuntimeException e) {
            return null;
        }
    }

    /**
     * Converts a number of a cursor, for instance an {@code Integer} key for a {@code Short} attribute, to the
     * type of the attribute. Other values are returned as they are.
     */
    static Object convert(final Object value, final Class<?> type) {
        if (!(value instanceof Number number) || type == null || type.isInstance(value)) {
            return value;
        }
        if (type == Long.class || type == long.class) {
            return number.longValue();
        }
        if (type == Integer.class || type == int.class) {
            return number.intValue();
        }
        if (type == Short.class || type == short.class) {
            return number.shortValue();
        }
        if (type == Byte.class || type == byte.class) {
            return number.byteValue();
        }
        if (type == Double.class || type == double.class) {
            return number.doubleValue();
        }
        if (type == Float.class || type == float.class) {
            return number.floatValue();
        }
        if (type == BigInteger.class) {
            return new BigDecimal(number.toString()).toBigInteger();
        }
        if (type == BigDecimal.class) {
            return new BigDecimal(number.toString());
        }
        return value;
    }

    private static String idAttribute(final EntityManager em, final Class<?> entityClass) {
        try {
            for (final SingularAttribute<?, ?> attribute
                : em.getMetamodel().entity(entityClass).getSingularAttributes()) {
                if (attribute.isId()) {
                    return attribute.getName();
                }
            }
        } catch (final RuntimeException e) {
            // not an entity the metamodel knows
        }
        throw new UnsupportedOperationException("Cursor-based pagination of " + entityClass.getName()
            + " requires sort criteria that form a unique key");
    }

    /**
     * Creates the cursor of an entity from the values of the sort criteria.
     */
    static PageRequest.Cursor cursor(final Object entity, final List<Sort<?>> sorts) {
        final Object[] key = new Object[sorts.size()];
        for (int i = 0; i < key.length; i++) {
            Object value = entity;
            for (final String name : sorts.get(i).property().split("\\.")) {
                value = value == null ? null : attributeValue(value, name);
            }
            key[i] = value;
        }
        return PageRequest.Cursor.forKey(key);
    }

    /**
     * Reads an attribute of an entity or embeddable through its getter or, without one, its field.
     */
    private static Object attributeValue(final Object object, final String name) {
        final String capitalized = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (final String accessor : new String[]{"get" + capitalized, "is" + capitalized, name}) {
            try {
                final Method method = object.getClass().getMethod(accessor);
                if (method.getReturnType() != void.class && !Modifier.isStatic(method.getModifiers())) {
                    return method.invoke(object);
                }
            } catch (final NoSuchMethodException e) {
                // try the next accessor
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot read " + name + " of " + object, e);
            }
        }
        for (Class<?> type = object.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            try {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            } catch (final NoSuchFieldException e) {
                // look in the superclass
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot read " + name + " of " + object, e);
            }
        }
        throw new IllegalArgumentException("The sort criterion " + name + " is not an attribute of "
            + object.getClass().getName());
    }
}
