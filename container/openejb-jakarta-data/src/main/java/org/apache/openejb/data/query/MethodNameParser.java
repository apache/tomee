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

import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/**
 * Parses repository method names following the Jakarta Data <em>Query by Method Name</em> grammar:
 * <pre>
 * query       : find | action
 * find        : "find" limit? ignoredText? restriction? order?
 * action      : ("delete" | "count" | "exists") ignoredText? restriction?
 * restriction : "By" predicate
 * limit       : "First" max?
 * predicate   : condition (("And" | "Or") condition)*
 * condition   : property "IgnoreCase"? "Not"? operator?
 * order       : "OrderBy" (property ("Asc" | "Desc")?)+
 * </pre>
 */
public final class MethodNameParser {

    private static final String FIND = "find";
    private static final String DELETE = "delete";
    private static final String COUNT = "count";
    private static final String EXISTS = "exists";
    private static final String FIRST = "First";
    private static final String BY = "By";
    private static final String ORDER_BY = "OrderBy";
    private static final String NOT = "Not";
    private static final String IGNORE_CASE = "IgnoreCase";

    // Derived from Operator enum, sorted longest-first to match greedily.
    // NOT and NOT_NULL are not suffixes of their own: they are the negated forms of EQUAL and NULL.
    private static final String[] OPERATOR_SUFFIXES;
    static {
        OPERATOR_SUFFIXES = Arrays.stream(Operator.values())
            .filter(op -> op != Operator.NOT && op != Operator.NOT_NULL)
            .map(Operator::suffix)
            .sorted((a, b) -> Integer.compare(b.length(), a.length()))
            .toArray(String[]::new);
    }

    private MethodNameParser() {
    }

    public static ParsedQuery parse(final String methodName) {
        return parse(methodName, null);
    }

    /**
     * Parses the method name. When the entity class is known, it is used to tell a keyword apart
     * from the end of a property name: for {@code findByLoggedIn} an entity that has a
     * {@code loggedIn} attribute gets an equality condition instead of an {@code In} condition
     * on {@code logged}.
     *
     * @param methodName  the repository method name
     * @param entityClass the entity the query applies to, or {@code null} if unknown
     * @return the parsed query, or {@code null} if the name is not a method name query
     */
    public static ParsedQuery parse(final String methodName, final Class<?> entityClass) {
        final Action action;
        String toParse;
        int first = 0;

        if (startsWithKeyword(methodName, FIND)) {
            action = Action.FIND;
            toParse = methodName.substring(FIND.length());
            if (toParse.equals(FIRST) || startsWithKeyword(toParse, FIRST)) {
                toParse = toParse.substring(FIRST.length());
                int digits = 0;
                while (digits < toParse.length() && Character.isDigit(toParse.charAt(digits))) {
                    digits++;
                }
                if (digits == 0) {
                    first = 1;
                } else {
                    first = Integer.parseInt(toParse.substring(0, digits));
                    if (first < 1) {
                        throw new UnsupportedOperationException("The First keyword of method " + methodName
                            + " must be followed by a positive number");
                    }
                    toParse = toParse.substring(digits);
                }
            }
        } else if (startsWithKeyword(methodName, DELETE)) {
            action = Action.DELETE;
            toParse = methodName.substring(DELETE.length());
        } else if (startsWithKeyword(methodName, COUNT)) {
            action = Action.COUNT;
            toParse = methodName.substring(COUNT.length());
        } else if (startsWithKeyword(methodName, EXISTS)) {
            action = Action.EXISTS;
            toParse = methodName.substring(EXISTS.length());
        } else {
            return null;
        }

        // Extract OrderBy suffix (only find queries may order)
        final List<OrderClause> orderClauses = new ArrayList<>();
        final int orderByIdx = action == Action.FIND ? toParse.indexOf(ORDER_BY) : -1;
        if (orderByIdx >= 0) {
            final String orderPart = toParse.substring(orderByIdx + ORDER_BY.length());
            toParse = toParse.substring(0, orderByIdx);
            parseOrderBy(orderPart, orderClauses);
        }

        // Skip the ignored text up to the By keyword; without By there is no restriction
        final int byIdx = toParse.indexOf(BY);
        toParse = byIdx >= 0 ? toParse.substring(byIdx + BY.length()) : "";

        // Split by And/Or
        final List<Condition> conditions = new ArrayList<>();
        if (!toParse.isEmpty()) {
            parseConditions(toParse, conditions, propertyResolver(entityClass));
        }

        return new ParsedQuery(action, conditions, orderClauses, first);
    }

    /**
     * True if the name starts with the keyword, followed by more text that does not continue the
     * keyword as a lower case word, e.g. {@code findAll} but neither {@code find} nor {@code finder}.
     */
    private static boolean startsWithKeyword(final String name, final String keyword) {
        return name.startsWith(keyword) && name.length() > keyword.length()
            && !Character.isLowerCase(name.charAt(keyword.length()));
    }

    private static void parseConditions(final String input, final List<Condition> conditions,
                                        final Predicate<String> isProperty) {
        // Split by "And" and "Or" while tracking the connector
        final List<String> parts = new ArrayList<>();
        final List<Connector> connectors = new ArrayList<>();

        String remaining = input;
        while (!remaining.isEmpty()) {
            final int andIdx = findConnector(remaining, "And");
            final int orIdx = findConnector(remaining, "Or");

            if (andIdx < 0 && orIdx < 0) {
                parts.add(remaining);
                break;
            }

            if (andIdx >= 0 && (orIdx < 0 || andIdx < orIdx)) {
                parts.add(remaining.substring(0, andIdx));
                connectors.add(Connector.AND);
                remaining = remaining.substring(andIdx + 3);
            } else {
                parts.add(remaining.substring(0, orIdx));
                connectors.add(Connector.OR);
                remaining = remaining.substring(orIdx + 2);
            }
        }

        for (int i = 0; i < parts.size(); i++) {
            conditions.add(parseConditionPart(parts.get(i), i == 0 ? Connector.AND : connectors.get(i - 1), isProperty));
        }
    }

    private static int findConnector(final String input, final String connector) {
        // Find "And" or "Or" that separates property conditions
        // Must not be at position 0 and must be followed by uppercase letter
        int idx = input.indexOf(connector);
        while (idx > 0) {
            if (idx + connector.length() < input.length()
                && Character.isUpperCase(input.charAt(idx + connector.length()))) {
                return idx;
            }
            idx = input.indexOf(connector, idx + 1);
        }
        return -1;
    }

    private static Condition parseConditionPart(final String part, final Connector connector,
                                                final Predicate<String> isProperty) {
        final List<Condition> candidates = new ArrayList<>();

        String operatorSuffix = null;
        for (final String op : OPERATOR_SUFFIXES) {
            if (part.endsWith(op) && part.length() > op.length()) {
                operatorSuffix = op;
                break;
            }
        }

        // The most specific reading comes first: operator, then Not, then IgnoreCase stripped off.
        // Less specific readings keep the keyword as the end of the property name.
        if (operatorSuffix != null) {
            addCandidates(part.substring(0, part.length() - operatorSuffix.length()),
                Operator.fromSuffix(operatorSuffix), connector, candidates);
        }
        addCandidates(part, Operator.EQUAL, connector, candidates);

        if (isProperty != null) {
            for (final Condition candidate : candidates) {
                if (isProperty.test(candidate.property())) {
                    return candidate;
                }
            }
        }
        return candidates.get(0);
    }

    private static void addCandidates(final String base, final Operator operator, final Connector connector,
                                      final List<Condition> candidates) {
        if (base.endsWith(NOT) && base.length() > NOT.length()) {
            addIgnoreCaseCandidates(base.substring(0, base.length() - NOT.length()), operator, true, connector, candidates);
        }
        addIgnoreCaseCandidates(base, operator, false, connector, candidates);
    }

    private static void addIgnoreCaseCandidates(final String base, final Operator operator, final boolean negated,
                                                final Connector connector, final List<Condition> candidates) {
        if (base.endsWith(IGNORE_CASE) && base.length() > IGNORE_CASE.length()) {
            candidates.add(condition(base.substring(0, base.length() - IGNORE_CASE.length()),
                operator, negated, true, connector));
        }
        candidates.add(condition(base, operator, negated, false, connector));
    }

    private static Condition condition(final String property, final Operator operator, final boolean negated,
                                       final boolean ignoreCase, final Connector connector) {
        // Not on its own (or NotEqual) and NotNull keep their dedicated operators
        if (negated && operator == Operator.EQUAL) {
            return new Condition(StringUtils.uncapitalize(property), Operator.NOT, connector, false, ignoreCase);
        }
        if (negated && operator == Operator.NULL) {
            return new Condition(StringUtils.uncapitalize(property), Operator.NOT_NULL, connector, false, ignoreCase);
        }
        return new Condition(StringUtils.uncapitalize(property), operator, connector, negated, ignoreCase);
    }

    /**
     * Returns a predicate that tells whether a name is a persistent attribute of the entity
     * (a field or a getter in its class hierarchy), or {@code null} if the entity is unknown.
     */
    private static Predicate<String> propertyResolver(final Class<?> entityClass) {
        if (entityClass == null || entityClass == Object.class) {
            return null;
        }
        return name -> hasProperty(entityClass, name);
    }

    private static boolean hasProperty(final Class<?> entityClass, final String name) {
        if (name.isEmpty()) {
            return false;
        }
        final String capitalized = StringUtils.capitalize(name);
        for (Class<?> c = entityClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (final Field field : c.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    return true;
                }
            }
            for (final Method method : c.getDeclaredMethods()) {
                if (method.getParameterCount() == 0
                    && (method.getName().equals("get" + capitalized) || method.getName().equals("is" + capitalized))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void parseOrderBy(final String orderPart, final List<OrderClause> orderClauses) {
        // OrderByNameAscAgeDesc -> [name ASC, age DESC]
        String remaining = orderPart;
        while (!remaining.isEmpty()) {
            // Try to find Asc or Desc in the middle first (followed by uppercase = another clause)
            final int ascIdx = findDirectionSuffix(remaining, "Asc");
            final int descIdx = findDirectionSuffix(remaining, "Desc");

            if (ascIdx > 0 && (descIdx < 0 || ascIdx < descIdx)) {
                final String prop = StringUtils.uncapitalize(remaining.substring(0, ascIdx));
                orderClauses.add(new OrderClause(prop, true));
                remaining = remaining.substring(ascIdx + 3);
            } else if (descIdx > 0) {
                final String prop = StringUtils.uncapitalize(remaining.substring(0, descIdx));
                orderClauses.add(new OrderClause(prop, false));
                remaining = remaining.substring(descIdx + 4);
            } else if (remaining.endsWith("Desc")) {
                final String prop = StringUtils.uncapitalize(remaining.substring(0, remaining.length() - 4));
                orderClauses.add(new OrderClause(prop, false));
                break;
            } else if (remaining.endsWith("Asc")) {
                final String prop = StringUtils.uncapitalize(remaining.substring(0, remaining.length() - 3));
                orderClauses.add(new OrderClause(prop, true));
                break;
            } else {
                // Default ascending
                orderClauses.add(new OrderClause(StringUtils.uncapitalize(remaining), true));
                break;
            }
        }
    }

    private static int findDirectionSuffix(final String input, final String suffix) {
        int idx = input.indexOf(suffix);
        while (idx > 0) {
            if (idx + suffix.length() < input.length()
                && Character.isUpperCase(input.charAt(idx + suffix.length()))) {
                return idx;
            }
            idx = input.indexOf(suffix, idx + 1);
        }
        return -1;
    }

    public enum Action {
        FIND, DELETE, COUNT, EXISTS
    }

    public enum Connector {
        AND, OR
    }

    public enum Operator {
        EQUAL("Equal"),
        GREATER_THAN("GreaterThan"), GREATER_THAN_EQUAL("GreaterThanEqual"),
        LESS_THAN("LessThan"), LESS_THAN_EQUAL("LessThanEqual"),
        LIKE("Like"), STARTS_WITH("StartsWith"), ENDS_WITH("EndsWith"), CONTAINS("Contains"),
        BETWEEN("Between"), IN("In"),
        /** Not equal: the {@code Not} keyword without another operator, or {@code NotEqual}. */
        NOT("Not"),
        NULL("Null"), NOT_NULL("NotNull"),
        TRUE("True"), FALSE("False");

        private final String suffix;

        Operator(final String suffix) {
            this.suffix = suffix;
        }

        public String suffix() {
            return suffix;
        }

        public static Operator fromSuffix(final String s) {
            for (final Operator op : values()) {
                if (op.suffix.equals(s)) {
                    return op;
                }
            }
            return EQUAL;
        }

        public int parameterCount() {
            return switch (this) {
                case NULL, NOT_NULL, TRUE, FALSE -> 0;
                case BETWEEN -> 2;
                default -> 1;
            };
        }
    }

    /**
     * A single condition of the restriction.
     *
     * @param negated    true if the {@code Not} keyword negates the operator, e.g. {@code NotIn}
     *                   or {@code NotLike}. {@code Not} alone and {@code NotNull} are expressed by
     *                   the {@link Operator#NOT} and {@link Operator#NOT_NULL} operators instead.
     * @param ignoreCase true if the {@code IgnoreCase} keyword applies to the condition
     */
    public record Condition(String property, Operator operator, Connector connector,
                            boolean negated, boolean ignoreCase) {

        public Condition(final String property, final Operator operator, final Connector connector) {
            this(property, operator, connector, false, false);
        }
    }

    public record OrderClause(String property, boolean ascending) {
    }

    /**
     * @param first the maximum number of results requested by the {@code First} keyword, or 0 if none
     */
    public record ParsedQuery(Action action, List<Condition> conditions, List<OrderClause> orderClauses, int first) {
        public ParsedQuery {
            conditions = Collections.unmodifiableList(conditions);
            orderClauses = Collections.unmodifiableList(orderClauses);
        }

        public ParsedQuery(final Action action, final List<Condition> conditions, final List<OrderClause> orderClauses) {
            this(action, conditions, orderClauses, 0);
        }
    }
}
