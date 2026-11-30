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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Translates the abbreviated JDQL syntax of Jakarta Data into JPQL that every JPA provider understands.
 *
 * <p>JDQL has no identification variables: the select clause and the from clause of a select statement
 * are optional, attributes are referenced without a qualifier and the queried entity itself is referenced
 * with {@code THIS}. The translator gives the queried entity the identification variable {@value #ALIAS},
 * qualifies the attribute references of the entity with it and replaces {@code THIS} by it, for example
 * {@code SELECT name WHERE age > ?1} becomes {@code SELECT e.name FROM Person e WHERE e.age > ?1}.
 * An empty or blank query selects all entities.</p>
 *
 * <p>A query that already declares an identification variable for its entity is JPQL and returned as it is.</p>
 */
public final class JdqlTranslator {

    /**
     * The identification variable the translated query gives the queried entity.
     */
    public static final String ALIAS = "e";

    private static final Set<String> CLAUSE_KEYWORDS = Set.of("SELECT", "FROM", "WHERE", "GROUP", "HAVING", "ORDER");

    private static final Set<String> ALIAS_TERMINATORS = Set.of("WHERE", "ORDER", "GROUP", "HAVING", "JOIN",
        "LEFT", "INNER", "OUTER", "FETCH", "UNION");

    private JdqlTranslator() {
    }

    /**
     * Translates a JDQL query into JPQL.
     *
     * @param query      the JDQL or JPQL query
     * @param entityName the name of the entity a select statement without a from clause queries
     * @param attributes the attribute names of an entity by entity name, empty for an unknown entity
     * @return the JPQL query
     */
    public static String toJpql(final String query, final String entityName,
                                final Function<String, Set<String>> attributes) {
        final List<Token> tokens = tokenize(query);
        if (tokens.isEmpty()) {
            return "SELECT " + ALIAS + " FROM " + entityName + " " + ALIAS;
        }

        final String first = tokens.get(0).upper();
        if ("UPDATE".equals(first)) {
            return translateUpdate(query, tokens, attributes);
        }
        if ("DELETE".equals(first)) {
            return translateDelete(query, tokens, attributes);
        }
        return translateSelect(query, tokens, entityName, attributes);
    }

    /**
     * {@code UPDATE Entity SET ... [WHERE ...]} gets an identification variable, JPQL is returned as it is.
     */
    private static String translateUpdate(final String query, final List<Token> tokens,
                                          final Function<String, Set<String>> attributes) {
        if (tokens.size() < 3 || tokens.get(1).kind() != Kind.IDENTIFIER || !"SET".equals(tokens.get(2).upper())) {
            return query;
        }
        final String entity = tokens.get(1).text();
        return "UPDATE " + entity + " " + ALIAS + " "
            + qualify(query.substring(tokens.get(2).start()).strip(), attributes.apply(entity));
    }

    /**
     * {@code DELETE FROM Entity [WHERE ...]} gets an identification variable, JPQL is returned as it is.
     */
    private static String translateDelete(final String query, final List<Token> tokens,
                                          final Function<String, Set<String>> attributes) {
        if (tokens.size() < 3 || !"FROM".equals(tokens.get(1).upper()) || tokens.get(2).kind() != Kind.IDENTIFIER) {
            return query;
        }
        final String entity = tokens.get(2).text();
        if (tokens.size() == 3) {
            return "DELETE FROM " + entity + " " + ALIAS;
        }
        if (!"WHERE".equals(tokens.get(3).upper())) {
            return query;
        }
        return "DELETE FROM " + entity + " " + ALIAS + " "
            + qualify(query.substring(tokens.get(3).start()).strip(), attributes.apply(entity));
    }

    /**
     * {@code [SELECT ...] [FROM Entity] [WHERE ...] [ORDER BY ...]} becomes a complete select statement.
     */
    private static String translateSelect(final String query, final List<Token> tokens, final String entityName,
                                          final Function<String, Set<String>> attributes) {
        // the top level clauses, by the index of the token that starts them
        int select = -1;
        int from = -1;
        int rest = -1;
        for (int i = 0; i < tokens.size(); i++) {
            final Token token = tokens.get(i);
            if (token.depth() != 0 || token.kind() != Kind.IDENTIFIER || !CLAUSE_KEYWORDS.contains(token.upper())
                || i > 0 && tokens.get(i - 1).isDot()) {
                continue;
            }
            switch (token.upper()) {
                case "SELECT" -> select = i == 0 ? i : select;
                case "FROM" -> from = from < 0 && rest < 0 ? i : from;
                default -> rest = rest < 0 ? i : rest;
            }
        }
        if (select < 0 && from < 0 && rest != 0) {
            // neither a select, from, where nor order by clause comes first
            return query;
        }

        String entity = entityName;
        if (from >= 0) {
            final int end = rest < 0 ? tokens.size() : rest;
            if (from + 1 >= end || tokens.get(from + 1).kind() != Kind.IDENTIFIER) {
                return query;
            }
            entity = tokens.get(from + 1).text();
            if (from + 2 < end) {
                // JPQL with an identification variable (FROM Entity e, FROM Entity AS e, joins)
                if (select < 0) {
                    final Token variable = tokens.get(from + 2);
                    final String alias = "AS".equals(variable.upper()) && from + 3 < end
                        ? tokens.get(from + 3).text()
                        : variable.text();
                    return "SELECT " + alias + " " + query.strip();
                }
                return query;
            }
        }

        final Set<String> entityAttributes = attributes.apply(entity);
        final StringBuilder jpql = new StringBuilder("SELECT ");
        if (select >= 0) {
            final int end = from >= 0 ? from : rest >= 0 ? rest : tokens.size();
            if (end == select + 1) {
                return query;
            }
            jpql.append(qualify(query.substring(tokens.get(select + 1).start(), tokens.get(end - 1).end()),
                entityAttributes));
        } else {
            jpql.append(ALIAS);
        }
        jpql.append(" FROM ").append(entity).append(' ').append(ALIAS);
        if (rest >= 0) {
            jpql.append(' ').append(qualify(query.substring(tokens.get(rest).start()).strip(), entityAttributes));
        }
        return jpql.toString();
    }

    /**
     * Qualifies the attribute references of a JDQL fragment with the identification variable and replaces
     * {@code THIS} by it. String literals, parameters, function names and path continuations
     * ({@code address.city}) are left as they are.
     */
    static String qualify(final String fragment, final Set<String> attributes) {
        final List<Token> tokens = tokenize(fragment);
        final StringBuilder result = new StringBuilder(fragment.length() + 16);
        int copied = 0;
        for (int i = 0; i < tokens.size(); i++) {
            final Token token = tokens.get(i);
            if (token.kind() != Kind.IDENTIFIER || i > 0 && tokens.get(i - 1).isDot()) {
                continue;
            }
            final String replacement;
            if ("THIS".equals(token.upper())) {
                replacement = ALIAS;
            } else if (attributes.contains(token.text())
                && !(i + 1 < tokens.size() && "(".equals(tokens.get(i + 1).text()))) {
                replacement = ALIAS + "." + token.text();
            } else {
                continue;
            }
            result.append(fragment, copied, token.start()).append(replacement);
            copied = token.end();
        }
        return result.append(fragment, copied, fragment.length()).toString();
    }

    /**
     * Whether the (translated) query is an update or delete statement.
     */
    public static boolean isUpdateOrDelete(final String jpql) {
        final List<Token> tokens = tokenize(jpql);
        if (tokens.isEmpty()) {
            return false;
        }
        final String first = tokens.get(0).upper();
        return "UPDATE".equals(first) || "DELETE".equals(first);
    }

    /**
     * Returns the names of the named parameters ({@code :name}) of a query, in the order of their first use.
     */
    public static Set<String> namedParameters(final String jpql) {
        final Set<String> names = new LinkedHashSet<>();
        for (final Token token : tokenize(jpql)) {
            if (token.kind() == Kind.NAMED_PARAMETER) {
                names.add(token.text().substring(1));
            }
        }
        return names;
    }

    /**
     * Returns the highest position of the ordinal parameters ({@code ?1}) of a query, {@code 0} if it has none.
     */
    public static int maxOrdinalParameter(final String jpql) {
        int max = 0;
        for (final int position : ordinalParameters(jpql)) {
            max = Math.max(max, position);
        }
        return max;
    }

    /**
     * Returns the positions of the ordinal parameters ({@code ?1}) of a query, in the order of their first use.
     */
    public static Set<Integer> ordinalParameters(final String jpql) {
        final List<Token> tokens = tokenize(jpql);
        final Set<Integer> positions = new LinkedHashSet<>();
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (isOrdinalMarker(tokens.get(i), tokens.get(i + 1))) {
                positions.add(Integer.parseInt(tokens.get(i + 1).text()));
            }
        }
        return positions;
    }

    /**
     * Renumbers the ordinal parameters of a query by their rank, so that they start at {@code ?1} and have no gaps,
     * for example {@code ?2 ... ?4} becomes {@code ?1 ... ?2}. A query whose ordinal parameters already have no
     * gaps is returned unchanged.
     */
    public static String compactOrdinals(final String jpql) {
        final List<Integer> positions = ordinalParameters(jpql).stream().sorted().toList();
        if (positions.isEmpty() || positions.get(positions.size() - 1) == positions.size()) {
            return jpql;
        }
        final List<Token> tokens = tokenize(jpql);
        final StringBuilder result = new StringBuilder(jpql);
        for (int i = tokens.size() - 2; i >= 0; i--) {
            final Token next = tokens.get(i + 1);
            if (isOrdinalMarker(tokens.get(i), next)) {
                result.replace(next.start(), next.end(),
                    String.valueOf(positions.indexOf(Integer.parseInt(next.text())) + 1));
            }
        }
        return result.toString();
    }

    private static boolean isOrdinalMarker(final Token token, final Token next) {
        return "?".equals(token.text()) && token.kind() == Kind.OTHER
            && next.kind() == Kind.IDENTIFIER && next.start() == token.end()
            && next.text().chars().allMatch(Character::isDigit);
    }

    /**
     * Returns the identification variable of the entity of the first from clause of the statement itself,
     * ignoring string literals and subqueries, or {@code null} when the entity has none.
     */
    public static String entityAlias(final String jpql) {
        final List<Token> tokens = tokenize(jpql);
        for (int i = 0; i < tokens.size(); i++) {
            final Token token = tokens.get(i);
            if (token.depth() != 0 || token.kind() != Kind.IDENTIFIER || !"FROM".equals(token.upper())
                || i > 0 && tokens.get(i - 1).isDot()) {
                continue;
            }
            // the entity name, which can be qualified
            int next = i + 1;
            if (next >= tokens.size() || tokens.get(next).kind() != Kind.IDENTIFIER) {
                return null;
            }
            next++;
            while (next + 1 < tokens.size() && tokens.get(next).isDot()
                && tokens.get(next + 1).kind() == Kind.IDENTIFIER) {
                next += 2;
            }
            if (next < tokens.size() && "AS".equals(tokens.get(next).upper())) {
                next++;
            }
            if (next >= tokens.size() || tokens.get(next).kind() != Kind.IDENTIFIER
                || ALIAS_TERMINATORS.contains(tokens.get(next).upper())) {
                return null;
            }
            return tokens.get(next).text();
        }
        return null;
    }

    /**
     * Adds a condition to the where clause of a select statement: {@code WHERE (where) AND (condition)},
     * or {@code WHERE condition} for a statement without a where clause.
     *
     * @param jpql      the select statement
     * @param condition the condition, or {@code null} to only check that a condition can be added
     *
     * @throws UnsupportedOperationException if the statement has an order by, group by or having clause, which
     *                                       the condition cannot be appended after
     */
    public static String restrict(final String jpql, final String condition) {
        final List<Token> tokens = tokenize(jpql);
        Token where = null;
        for (int i = 0; i < tokens.size(); i++) {
            final Token token = tokens.get(i);
            if (token.depth() != 0 || token.kind() != Kind.IDENTIFIER || i > 0 && tokens.get(i - 1).isDot()) {
                continue;
            }
            switch (token.upper()) {
                case "WHERE" -> where = where == null ? token : where;
                case "ORDER", "GROUP", "HAVING" -> {
                    if (!"ORDER".equals(token.upper()) || i + 1 < tokens.size()
                        && "BY".equals(tokens.get(i + 1).upper())) {
                        throw new UnsupportedOperationException("The query " + jpql + " must end with its where "
                            + "clause for cursor-based pagination, sort criteria come from @OrderBy, Sort or Order");
                    }
                }
                default -> {
                }
            }
        }
        if (condition == null) {
            return jpql;
        }
        if (where == null) {
            return jpql.strip() + " WHERE " + condition;
        }
        return jpql.substring(0, where.end()) + " (" + jpql.substring(where.end()).strip() + ") AND (" + condition
            + ")";
    }

    /**
     * Derives the query that counts the results of a select statement: the select clause becomes
     * {@code COUNT(variable)}, or {@code COUNT(DISTINCT expression)} for a distinct select clause,
     * and the order by clause is dropped.
     *
     * @throws UnsupportedOperationException if the query is not a select statement with a from clause
     */
    public static String countQuery(final String jpql) {
        final List<Token> tokens = tokenize(jpql);
        int from = -1;
        int orderBy = -1;
        for (int i = 0; i < tokens.size(); i++) {
            final Token token = tokens.get(i);
            if (token.depth() != 0 || token.kind() != Kind.IDENTIFIER || i > 0 && tokens.get(i - 1).isDot()) {
                continue;
            }
            if ("FROM".equals(token.upper()) && from < 0) {
                from = i;
            } else if ("ORDER".equals(token.upper()) && i + 1 < tokens.size()
                && "BY".equals(tokens.get(i + 1).upper())) {
                orderBy = i;
            }
        }
        if (tokens.isEmpty() || !"SELECT".equals(tokens.get(0).upper()) || from < 2
            || from + 1 >= tokens.size()) {
            throw new UnsupportedOperationException("Cannot derive a count query from " + jpql);
        }

        final String count;
        if ("DISTINCT".equals(tokens.get(1).upper())) {
            if (from < 3) {
                throw new UnsupportedOperationException("Cannot derive a count query from " + jpql);
            }
            count = "COUNT(DISTINCT " + jpql.substring(tokens.get(2).start(), tokens.get(from - 1).end()) + ")";
        } else {
            // the identification variable of the entity
            final Token variable = from + 2 < tokens.size() && "AS".equals(tokens.get(from + 2).upper())
                ? tokens.get(Math.min(from + 3, tokens.size() - 1))
                : from + 2 < tokens.size() ? tokens.get(from + 2) : null;
            if (variable == null || variable.kind() != Kind.IDENTIFIER
                || CLAUSE_KEYWORDS.contains(variable.upper())) {
                throw new UnsupportedOperationException("Cannot derive a count query from " + jpql);
            }
            count = "COUNT(" + variable.text() + ")";
        }
        final int end = orderBy < 0 ? jpql.length() : tokens.get(orderBy).start();
        return "SELECT " + count + " " + jpql.substring(tokens.get(from).start(), end).strip();
    }

    private enum Kind {
        IDENTIFIER, STRING, NAMED_PARAMETER, OTHER
    }

    private record Token(Kind kind, String text, int start, int end, int depth) {

        String upper() {
            return kind == Kind.IDENTIFIER ? text.toUpperCase(Locale.ROOT) : text;
        }

        boolean isDot() {
            return kind == Kind.OTHER && ".".equals(text);
        }
    }

    /**
     * Splits a query into identifiers, string literals, named parameters and other characters, and tracks
     * the parenthesis depth of each token. Whitespace is dropped and numbers are identifiers.
     */
    private static List<Token> tokenize(final String query) {
        final List<Token> tokens = new ArrayList<>();
        final int length = query.length();
        int depth = 0;
        int i = 0;
        while (i < length) {
            final char c = query.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '\'') {
                int end = i + 1;
                while (end < length) {
                    if (query.charAt(end) == '\'') {
                        if (end + 1 < length && query.charAt(end + 1) == '\'') {
                            end += 2;
                            continue;
                        }
                        end++;
                        break;
                    }
                    end++;
                }
                tokens.add(new Token(Kind.STRING, query.substring(i, end), i, end, depth));
                i = end;
            } else if (c == ':' && i + 1 < length && Character.isJavaIdentifierStart(query.charAt(i + 1))) {
                final int end = identifierEnd(query, i + 1);
                tokens.add(new Token(Kind.NAMED_PARAMETER, query.substring(i, end), i, end, depth));
                i = end;
            } else if (Character.isJavaIdentifierPart(c)) {
                final int end = identifierEnd(query, i);
                tokens.add(new Token(Kind.IDENTIFIER, query.substring(i, end), i, end, depth));
                i = end;
            } else {
                if (c == ')') {
                    depth--;
                }
                tokens.add(new Token(Kind.OTHER, String.valueOf(c), i, i + 1, depth));
                if (c == '(') {
                    depth++;
                }
                i++;
            }
        }
        return tokens;
    }

    private static int identifierEnd(final String query, final int start) {
        int end = start;
        while (end < query.length() && Character.isJavaIdentifierPart(query.charAt(end))) {
            end++;
        }
        return end;
    }
}
