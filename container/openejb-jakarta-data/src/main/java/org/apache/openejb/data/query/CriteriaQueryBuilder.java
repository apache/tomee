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

import jakarta.data.Limit;
import jakarta.data.Sort;
import jakarta.data.page.PageRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class CriteriaQueryBuilder {

    /**
     * A dynamic sort property is limited to an attribute name or a dotted
     * attribute path, e.g. {@code priority} or {@code address.city}.
     */
    private static final Pattern VALID_SORT_PROPERTY =
        Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");

    private static final Pattern ORDER_BY = Pattern.compile("\\bORDER\\s+BY\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern STRING_LITERAL = Pattern.compile("'(?:[^']|'')*'");

    private CriteriaQueryBuilder() {
    }

    // -- JPQL building (cacheable, no args dependency) --

    public static String buildFindJpql(final Class<?> entityClass,
                                       final MethodNameParser.ParsedQuery parsed) {
        final StringBuilder jpql = new StringBuilder(buildSelectJpql(entityClass, parsed));
        appendOrderByClause(jpql, parsed.orderClauses());
        return jpql.toString();
    }

    /**
     * Builds the find query without its ORDER BY clause.
     */
    public static String buildSelectJpql(final Class<?> entityClass,
                                         final MethodNameParser.ParsedQuery parsed) {
        final StringBuilder jpql = new StringBuilder("SELECT e FROM ")
            .append(entityClass.getSimpleName()).append(" e");

        appendWhereClause(jpql, parsed.conditions());

        return jpql.toString();
    }

    public static String buildCountJpql(final Class<?> entityClass,
                                        final MethodNameParser.ParsedQuery parsed) {
        final StringBuilder jpql = new StringBuilder("SELECT COUNT(e) FROM ")
            .append(entityClass.getSimpleName()).append(" e");

        appendWhereClause(jpql, parsed.conditions());

        return jpql.toString();
    }

    public static String buildDeleteJpql(final Class<?> entityClass,
                                         final MethodNameParser.ParsedQuery parsed) {
        final StringBuilder jpql = new StringBuilder("DELETE FROM ")
            .append(entityClass.getSimpleName()).append(" e");

        appendWhereClause(jpql, parsed.conditions());

        return jpql.toString();
    }

    // -- Query execution (per-call, binds args) --

    @SuppressWarnings("unchecked")
    public static <T> TypedQuery<T> executeFind(final EntityManager em, final Class<T> entityClass,
                                                 final String jpql,
                                                 final MethodNameParser.ParsedQuery parsed,
                                                 final Object[] args) {
        final ConditionArguments arguments = new ConditionArguments(parsed.conditions(), args);
        final String effectiveJpql = appendDynamicSort(arguments.expand(jpql), args);
        final TypedQuery<T> query = em.createQuery(effectiveJpql, entityClass);
        arguments.bind(query);
        applyPagination(query, args);
        if (parsed.first() > 0) {
            query.setMaxResults(parsed.first());
        }
        return query;
    }

    /**
     * Executes a find query that returns a {@link jakarta.data.page.CursoredPage}. The OrderBy of the method name
     * comes before the Sort, Order and Sort... parameters.
     */
    public static jakarta.data.page.CursoredPage<Object> executeCursoredFind(final EntityManager em,
                                                                          final Class<?> entityClass,
                                                                          final MethodNameParser.ParsedQuery parsed,
                                                                          final Object[] args) {
        final List<Sort<?>> staticSorts = new ArrayList<>();
        for (final MethodNameParser.OrderClause clause : parsed.orderClauses()) {
            staticSorts.add(clause.ascending() ? Sort.asc(clause.property()) : Sort.desc(clause.property()));
        }
        final ConditionArguments arguments = new ConditionArguments(parsed.conditions(), args);
        return CursoredPageExecutor.execute(em, new CursoredPageExecutor.CursorQuery(entityClass,
            arguments.expand(buildSelectJpql(entityClass, parsed)), "e",
            CursoredPageExecutor.combine(staticSorts, args),
            arguments.expand(buildCountJpql(entityClass, parsed)), 0, arguments::bind), args);
    }

    public static TypedQuery<Long> executeCount(final EntityManager em,
                                                 final String jpql,
                                                 final MethodNameParser.ParsedQuery parsed,
                                                 final Object[] args) {
        final ConditionArguments arguments = new ConditionArguments(parsed.conditions(), args);
        final TypedQuery<Long> query = em.createQuery(arguments.expand(jpql), Long.class);
        arguments.bind(query);
        return query;
    }

    public static long executeDelete(final EntityManager em,
                                     final String jpql,
                                     final MethodNameParser.ParsedQuery parsed,
                                     final Object[] args) {
        final ConditionArguments arguments = new ConditionArguments(parsed.conditions(), args);
        final jakarta.persistence.Query query = em.createQuery(arguments.expand(jpql));
        arguments.bind(query);
        return (long) query.executeUpdate();
    }

    // -- Shared helpers --

    private static void appendWhereClause(final StringBuilder jpql,
                                           final List<MethodNameParser.Condition> conditions) {
        if (conditions.isEmpty()) {
            return;
        }
        jpql.append(" WHERE ");
        for (int i = 0; i < conditions.size(); i++) {
            final MethodNameParser.Condition c = conditions.get(i);
            if (i > 0) {
                jpql.append(c.connector() == MethodNameParser.Connector.OR ? " OR " : " AND ");
            }
            appendCondition(jpql, c, "p" + i);
        }
    }

    private static void appendCondition(final StringBuilder jpql, final MethodNameParser.Condition c,
                                        final String paramName) {
        // IgnoreCase compares the lower case form of the attribute with the parameters, which are
        // bound in lower case (a LIKE pattern cannot be a function call in JPQL)
        final boolean ignoreCase = c.ignoreCase() && c.operator().parameterCount() > 0;
        final String property = ignoreCase ? "LOWER(e." + c.property() + ")" : "e." + c.property();
        final String param = ":" + paramName;
        final String not = c.negated() ? "NOT " : "";
        switch (c.operator()) {
            // the value of Contains, StartsWith and EndsWith can be a pattern (Jakarta Data 1.0 addendum)
            case LIKE, CONTAINS, STARTS_WITH, ENDS_WITH ->
                jpql.append(property).append(' ').append(not).append("LIKE ").append(param);
            // ConditionArguments.expand rewrites it per invocation for IgnoreCase, which is not portable JPQL,
            // and for an empty collection, which IN cannot take
            case IN -> jpql.append(property).append(' ').append(not).append("IN ").append(param);
            case BETWEEN -> jpql.append(property).append(' ').append(not).append("BETWEEN ").append(param)
                .append("a AND ").append(param).append('b');
            case NOT -> jpql.append(property).append(" <> ").append(param);
            case NULL -> jpql.append(property).append(c.negated() ? " IS NOT NULL" : " IS NULL");
            case NOT_NULL -> jpql.append(property).append(" IS NOT NULL");
            case EQUAL -> jpql.append(property).append(c.negated() ? " <> " : " = ").append(param);
            default -> {
                // Comparisons and boolean literals have no NOT form of their own
                if (c.negated()) {
                    jpql.append("NOT (");
                }
                switch (c.operator()) {
                    case GREATER_THAN -> jpql.append(property).append(" > ").append(param);
                    case GREATER_THAN_EQUAL -> jpql.append(property).append(" >= ").append(param);
                    case LESS_THAN -> jpql.append(property).append(" < ").append(param);
                    case LESS_THAN_EQUAL -> jpql.append(property).append(" <= ").append(param);
                    case TRUE -> jpql.append(property).append(" = TRUE");
                    case FALSE -> jpql.append(property).append(" = FALSE");
                    default -> jpql.append(property).append(" = ").append(param);
                }
                if (c.negated()) {
                    jpql.append(')');
                }
            }
        }
    }

    private static void appendOrderByClause(final StringBuilder jpql,
                                             final List<MethodNameParser.OrderClause> orderClauses) {
        if (orderClauses.isEmpty()) {
            return;
        }
        jpql.append(" ORDER BY ");
        for (int i = 0; i < orderClauses.size(); i++) {
            if (i > 0) {
                jpql.append(", ");
            }
            final MethodNameParser.OrderClause clause = orderClauses.get(i);
            jpql.append("e.").append(clause.property()).append(clause.ascending() ? " ASC" : " DESC");
        }
    }

    private static String appendDynamicSort(final String jpql, final Object[] args) {
        return appendSorts(jpql, "e", dynamicSorts(args));
    }

    /**
     * Collects the dynamic sort criteria of a repository method invocation in the order of the
     * parameters: a {@link Sort}, the sorts of an {@link jakarta.data.Order} and the elements of a
     * {@code Sort...} array. A {@link PageRequest} carries no sort criteria in Jakarta Data 1.0.
     */
    public static List<Sort<?>> dynamicSorts(final Object[] args) {
        if (args == null) {
            return List.of();
        }
        final List<Sort<?>> sorts = new ArrayList<>();
        for (final Object arg : args) {
            if (arg instanceof Sort<?> sort) {
                sorts.add(sort);
            } else if (arg instanceof jakarta.data.Order<?> order) {
                for (final Sort<?> sort : order.sorts()) {
                    sorts.add(sort);
                }
            } else if (arg instanceof Sort<?>[] array) {
                for (final Sort<?> sort : array) {
                    if (sort == null) {
                        throw new NullPointerException("A Sort of the sort criteria array is null");
                    }
                    sorts.add(sort);
                }
            }
        }
        return sorts;
    }

    /**
     * Appends dynamic sort criteria to a query. The sort criteria come after any ORDER BY of the
     * query itself, so a static sort (an OrderBy in the method name, {@code @OrderBy} or the ORDER BY
     * of a {@code @Query}) takes precedence over them.
     *
     * @param jpql  the query
     * @param alias the identification variable of the entity, or {@code null} or empty to leave
     *              the sort properties unqualified
     * @param sorts the dynamic sort criteria
     * @return the query with the sort criteria appended
     */
    public static String appendSorts(final String jpql, final String alias, final List<Sort<?>> sorts) {
        if (sorts.isEmpty()) {
            return jpql;
        }
        final StringBuilder result = new StringBuilder(jpql.stripTrailing());
        result.append(hasOrderBy(jpql) ? ", " : " ORDER BY ");
        for (int i = 0; i < sorts.size(); i++) {
            if (i > 0) {
                result.append(", ");
            }
            appendSortExpression(result, alias, sorts.get(i).property(), sorts.get(i).ignoreCase(),
                sorts.get(i).isAscending());
        }
        return result.toString();
    }

    /**
     * Appends one sort item, {@code [LOWER(]alias.property[)] ASC|DESC}.
     */
    static void appendSortExpression(final StringBuilder jpql, final String alias, final String property,
                                     final boolean ignoreCase, final boolean ascending) {
        final String path = alias == null || alias.isEmpty()
            ? validateSortProperty(property)
            : alias + "." + validateSortProperty(property);
        if (ignoreCase) {
            jpql.append("LOWER(").append(path).append(')');
        } else {
            jpql.append(path);
        }
        jpql.append(ascending ? " ASC" : " DESC");
    }

    /**
     * Whether the query has an ORDER BY clause outside of its string literals.
     */
    static boolean hasOrderBy(final String jpql) {
        return ORDER_BY.matcher(STRING_LITERAL.matcher(jpql).replaceAll("''")).find();
    }

    /**
     * Returns the property if it is a plain attribute name or a dotted attribute
     * path, otherwise throws {@link IllegalArgumentException}.
     */
    static String validateSortProperty(final String property) {
        if (property == null || !VALID_SORT_PROPERTY.matcher(property).matches()) {
            throw new IllegalArgumentException("Invalid sort property: " + property);
        }
        return property;
    }

    static boolean isSpecialParameter(final Class<?> type) {
        return jakarta.data.Limit.class.isAssignableFrom(type)
            || jakarta.data.Sort.class.isAssignableFrom(type)
            || type.isArray() && jakarta.data.Sort.class.isAssignableFrom(type.getComponentType())
            || jakarta.data.Order.class.isAssignableFrom(type)
            || jakarta.data.page.PageRequest.class.isAssignableFrom(type);
    }

    public static void applyPagination(final jakarta.persistence.Query query, final Object[] args) {
        if (args == null) {
            return;
        }
        for (final Object arg : args) {
            if (arg instanceof Limit limit) {
                query.setFirstResult((int) (limit.startAt() - 1));
                query.setMaxResults(limit.maxResults());
            } else if (arg instanceof PageRequest pageRequest) {
                query.setFirstResult((int) ((pageRequest.page() - 1) * pageRequest.size()));
                query.setMaxResults(pageRequest.size());
            }
        }
    }

    /**
     * The arguments of one invocation of a method name query, applied to its cached JPQL.
     *
     * <p>An IgnoreCase In condition is cached as {@code LOWER(e.attr) [NOT ]IN :pN}, but JPA only allows
     * a path expression in front of IN. {@link #expand} turns it into
     * {@code [NOT ](LOWER(e.attr) = :pN_0 OR LOWER(e.attr) = :pN_1 ...)}, sized to the collection of
     * this invocation, and {@link #bind} binds one parameter per element. A null element follows SQL IN
     * semantics: it equals nothing, and a NotIn with a null element is never true. An In condition that cannot
     * be true, including one with an empty collection (with or without IgnoreCase), becomes the parameter-free
     * {@code (e.attr IS NULL AND e.attr IS NOT NULL)}: the query stays valid, the other conditions are bound
     * as usual and the other side of an Or still applies.</p>
     */
    private static final class ConditionArguments {

        private final List<MethodNameParser.Condition> conditions;

        private final Object[] args;

        /**
         * The lower cased elements per condition index of the expanded IgnoreCase In conditions,
         * taken once so that expanding and binding see the same number of elements.
         */
        private final Map<Integer, List<Object>> expandedIn = new HashMap<>();

        /**
         * The condition indexes of the In conditions that are never true: an empty collection, or IgnoreCase
         * with null elements.
         */
        private final List<Integer> neverTrueIn = new ArrayList<>();

        /**
         * @throws IllegalArgumentException if the collection of a NotIn condition is empty
         */
        private ConditionArguments(final List<MethodNameParser.Condition> conditions, final Object[] args) {
            this.conditions = conditions;
            this.args = args;
            int paramIdx = 0;
            for (int i = 0; i < conditions.size(); i++) {
                final MethodNameParser.Condition c = conditions.get(i);
                if (c.operator() == MethodNameParser.Operator.IN && args != null && paramIdx < args.length
                    && args[paramIdx] instanceof Collection<?> col) {
                    inCondition(i, c, col);
                }
                paramIdx += c.operator().parameterCount();
            }
        }

        private void inCondition(final int i, final MethodNameParser.Condition c, final Collection<?> col) {
            if (col.isEmpty()) {
                if (c.negated()) {
                    // the cached JPQL cannot drop the condition, and NOT IN () is not valid SQL
                    throw new IllegalArgumentException("The collection for the NotIn condition on "
                        + c.property() + " must not be empty");
                }
                neverTrueIn.add(i);
                return;
            }
            if (!c.ignoreCase()) {
                return;
            }
            final List<Object> elements = new ArrayList<>(col.size());
            for (final Object element : col) {
                // under SQL IN semantics a null element equals nothing; expanded to "= :p" it would match NULL
                if (element != null) {
                    elements.add(lowerCase(element));
                }
            }
            // a null element leaves NOT IN unknown for every row, like the plain NotIn of the database
            if (c.negated() ? elements.size() < col.size() : elements.isEmpty()) {
                neverTrueIn.add(i);
            } else {
                expandedIn.put(i, elements);
            }
        }

        public String expand(final String jpql) {
            String result = jpql;
            for (final Map.Entry<Integer, List<Object>> entry : expandedIn.entrySet()) {
                final int i = entry.getKey();
                final String property = "LOWER(e." + conditions.get(i).property() + ")";
                final StringBuilder comparisons = new StringBuilder(32 * entry.getValue().size())
                    .append(conditions.get(i).negated() ? "NOT (" : "(");
                for (int k = 0; k < entry.getValue().size(); k++) {
                    if (k > 0) {
                        comparisons.append(" OR ");
                    }
                    comparisons.append(property).append(" = :p").append(i).append('_').append(k);
                }
                result = replaceCondition(result, i, comparisons.append(')').toString());
            }
            for (final int i : neverTrueIn) {
                final String path = "e." + conditions.get(i).property();
                result = replaceCondition(result, i, "(" + path + " IS NULL AND " + path + " IS NOT NULL)");
            }
            return result;
        }

        private String replaceCondition(final String jpql, final int i, final String replacement) {
            final MethodNameParser.Condition c = conditions.get(i);
            final String property = c.ignoreCase() ? "LOWER(e." + c.property() + ")" : "e." + c.property();
            final String cached = property + (c.negated() ? " NOT IN :p" : " IN :p") + i;
            final int at = indexOfParameterReference(jpql, cached);
            if (at < 0) {
                throw new IllegalStateException("No " + cached + " in " + jpql);
            }
            return jpql.substring(0, at) + replacement + jpql.substring(at + cached.length());
        }

        /**
         * Binds the arguments to the named parameters of the expanded query.
         */
        public void bind(final jakarta.persistence.Query query) {
            int paramIdx = 0;
            for (int i = 0; i < conditions.size(); i++) {
                final MethodNameParser.Condition c = conditions.get(i);
                final int paramCount = c.operator().parameterCount();
                if (paramCount == 1) {
                    Object value = args[paramIdx++];
                    if (neverTrueIn.contains(i)) {
                        continue;
                    }
                    final List<Object> elements = expandedIn.get(i);
                    if (elements != null) {
                        for (int k = 0; k < elements.size(); k++) {
                            query.setParameter("p" + i + "_" + k, elements.get(k));
                        }
                        continue;
                    }
                    if (c.ignoreCase()) {
                        value = lowerCase(value);
                    }
                    if (c.operator() == MethodNameParser.Operator.CONTAINS) {
                        value = "%" + value + "%";
                    } else if (c.operator() == MethodNameParser.Operator.STARTS_WITH) {
                        value = value + "%";
                    } else if (c.operator() == MethodNameParser.Operator.ENDS_WITH) {
                        value = "%" + value;
                    }
                    query.setParameter("p" + i, value);
                } else if (paramCount == 2) {
                    final Object low = args[paramIdx++];
                    final Object high = args[paramIdx++];
                    query.setParameter("p" + i + "a", c.ignoreCase() ? lowerCase(low) : low);
                    query.setParameter("p" + i + "b", c.ignoreCase() ? lowerCase(high) : high);
                }
            }
        }

        /**
         * Finds a parameter reference that is not just the prefix of a longer parameter name
         * ({@code :p1} in {@code :p12}).
         */
        private int indexOfParameterReference(final String jpql, final String reference) {
            int from = 0;
            while (true) {
                final int at = jpql.indexOf(reference, from);
                final int after = at + reference.length();
                if (at < 0 || after == jpql.length() || !Character.isJavaIdentifierPart(jpql.charAt(after))) {
                    return at;
                }
                from = at + 1;
            }
        }

        /**
         * Lower cases a String, or the Strings of a collection, for an IgnoreCase condition.
         */
        private Object lowerCase(final Object value) {
            if (value instanceof String str) {
                return str.toLowerCase(Locale.ROOT);
            }
            if (value instanceof Collection<?> col) {
                return col.stream().map(this::lowerCase).toList();
            }
            return value;
        }
    }
}
