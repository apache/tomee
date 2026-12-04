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
package org.apache.openejb.data.test;

import org.apache.openejb.data.query.MethodNameParser;
import org.apache.openejb.data.query.MethodNameParser.Action;
import org.apache.openejb.data.query.MethodNameParser.Condition;
import org.apache.openejb.data.query.MethodNameParser.Operator;
import org.apache.openejb.data.query.MethodNameParser.ParsedQuery;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MethodNameParserTest {

    @Test
    void parseSimpleFindBy() {
        final ParsedQuery result = MethodNameParser.parse("findByName");
        assertNotNull(result);
        assertEquals(Action.FIND, result.action());
        assertEquals(1, result.conditions().size());
        assertEquals("name", result.conditions().get(0).property());
        assertEquals(Operator.EQUAL, result.conditions().get(0).operator());
    }

    @Test
    void parseFindByMultipleConditions() {
        final ParsedQuery result = MethodNameParser.parse("findByNameAndAge");
        assertNotNull(result);
        assertEquals(Action.FIND, result.action());
        assertEquals(2, result.conditions().size());
        assertEquals("name", result.conditions().get(0).property());
        assertEquals("age", result.conditions().get(1).property());
    }

    @Test
    void parseFindByWithOperator() {
        final ParsedQuery result = MethodNameParser.parse("findByAgeGreaterThan");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals("age", result.conditions().get(0).property());
        assertEquals(Operator.GREATER_THAN, result.conditions().get(0).operator());
    }

    @Test
    void parseFindByWithOrderBy() {
        final ParsedQuery result = MethodNameParser.parse("findByAgeGreaterThanOrderByNameAsc");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals("age", result.conditions().get(0).property());
        assertEquals(Operator.GREATER_THAN, result.conditions().get(0).operator());
        assertEquals(1, result.orderClauses().size());
        assertEquals("name", result.orderClauses().get(0).property());
        assertTrue(result.orderClauses().get(0).ascending());
    }

    @Test
    void parseDeleteBy() {
        final ParsedQuery result = MethodNameParser.parse("deleteByName");
        assertNotNull(result);
        assertEquals(Action.DELETE, result.action());
        assertEquals(1, result.conditions().size());
        assertEquals("name", result.conditions().get(0).property());
    }

    @Test
    void parseCountBy() {
        final ParsedQuery result = MethodNameParser.parse("countByName");
        assertNotNull(result);
        assertEquals(Action.COUNT, result.action());
    }

    @Test
    void parseExistsBy() {
        final ParsedQuery result = MethodNameParser.parse("existsByEmail");
        assertNotNull(result);
        assertEquals(Action.EXISTS, result.action());
        assertEquals("email", result.conditions().get(0).property());
    }

    @Test
    void parseFindByBetween() {
        final ParsedQuery result = MethodNameParser.parse("findByAgeBetween");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals(Operator.BETWEEN, result.conditions().get(0).operator());
        assertEquals(2, result.conditions().get(0).operator().parameterCount());
    }

    @Test
    void parseFindByNull() {
        final ParsedQuery result = MethodNameParser.parse("findByEmailNull");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals(Operator.NULL, result.conditions().get(0).operator());
        assertEquals(0, result.conditions().get(0).operator().parameterCount());
    }

    @Test
    void parseFindByContains() {
        final ParsedQuery result = MethodNameParser.parse("findByNameContains");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals(Operator.CONTAINS, result.conditions().get(0).operator());
    }

    @Test
    void parseNonMatchingMethod() {
        assertNull(MethodNameParser.parse("getByName"));
        assertNull(MethodNameParser.parse("save"));
    }

    @Test
    void parseFindByLessThanEqual() {
        final ParsedQuery result = MethodNameParser.parse("findByAgeLessThanEqual");
        assertNotNull(result);
        assertEquals(1, result.conditions().size());
        assertEquals(Operator.LESS_THAN_EQUAL, result.conditions().get(0).operator());
    }

    @Test
    void parseFindFirst() {
        final ParsedQuery result = MethodNameParser.parse("findFirstByNameStartsWithOrderByAgeDesc");
        assertNotNull(result);
        assertEquals(Action.FIND, result.action());
        assertEquals(1, result.first());
        assertEquals("name", result.conditions().get(0).property());
        assertEquals(Operator.STARTS_WITH, result.conditions().get(0).operator());
        assertEquals("age", result.orderClauses().get(0).property());
    }

    @Test
    void parseFindFirstN() {
        final ParsedQuery result = MethodNameParser.parse("findFirst25ByAgeLessThan");
        assertNotNull(result);
        assertEquals(25, result.first());
        assertEquals("age", result.conditions().get(0).property());
        assertEquals(Operator.LESS_THAN, result.conditions().get(0).operator());
    }

    @Test
    void parseFindFirstZeroIsRejected() {
        assertThrows(UnsupportedOperationException.class, () -> MethodNameParser.parse("findFirst0ByName"));
    }

    @Test
    void parseFindWithoutFirstHasNoLimit() {
        assertEquals(0, MethodNameParser.parse("findByName").first());
    }

    @Test
    void parseIgnoredTextBeforeBy() {
        final ParsedQuery result = MethodNameParser.parse("findAllTasksByName");
        assertNotNull(result);
        assertEquals(Action.FIND, result.action());
        assertEquals("name", result.conditions().get(0).property());

        final ParsedQuery count = MethodNameParser.parse("countTasksByAgeGreaterThan");
        assertEquals(Action.COUNT, count.action());
        assertEquals("age", count.conditions().get(0).property());
    }

    @Test
    void parseFindWithoutRestriction() {
        final ParsedQuery result = MethodNameParser.parse("findFirst3OrderByAgeDesc");
        assertNotNull(result);
        assertEquals(3, result.first());
        assertTrue(result.conditions().isEmpty());
        assertEquals("age", result.orderClauses().get(0).property());
        assertFalse(result.orderClauses().get(0).ascending());
    }

    @Test
    void parseKeywordMustNotBeStartOfLongerWord() {
        assertNull(MethodNameParser.parse("finder"));
        assertNull(MethodNameParser.parse("counter"));
        // "Firstname" is ignored text, not the First keyword
        final ParsedQuery result = MethodNameParser.parse("findFirstnameByAge");
        assertNotNull(result);
        assertEquals(0, result.first());
    }

    @Test
    void parseIgnoreCase() {
        final ParsedQuery result = MethodNameParser.parse("findByNameIgnoreCase");
        assertNotNull(result);
        final Condition c = result.conditions().get(0);
        assertEquals("name", c.property());
        assertEquals(Operator.EQUAL, c.operator());
        assertTrue(c.ignoreCase());
        assertFalse(c.negated());
    }

    @Test
    void parseIgnoreCaseWithOperatorAndNotIn() {
        final ParsedQuery result = MethodNameParser.parse("findByHexadecimalIgnoreCaseBetweenAndHexadecimalNotIn");
        assertNotNull(result);
        assertEquals(2, result.conditions().size());
        final Condition between = result.conditions().get(0);
        assertEquals("hexadecimal", between.property());
        assertEquals(Operator.BETWEEN, between.operator());
        assertTrue(between.ignoreCase());
        assertFalse(between.negated());
        final Condition notIn = result.conditions().get(1);
        assertEquals("hexadecimal", notIn.property());
        assertEquals(Operator.IN, notIn.operator());
        assertTrue(notIn.negated());
        assertFalse(notIn.ignoreCase());
    }

    @Test
    void parseIgnoreCaseNot() {
        final Condition c = MethodNameParser.parse("findByNameIgnoreCaseNotLike").conditions().get(0);
        assertEquals("name", c.property());
        assertEquals(Operator.LIKE, c.operator());
        assertTrue(c.negated());
        assertTrue(c.ignoreCase());
    }

    @Test
    void parseNegatedOperators() {
        assertNegated("findByNameNotLike", Operator.LIKE);
        assertNegated("findByAgeNotBetween", Operator.BETWEEN);
        assertNegated("findByNameNotStartsWith", Operator.STARTS_WITH);
        assertNegated("findByNameNotContains", Operator.CONTAINS);
        assertNegated("findByAgeNotGreaterThan", Operator.GREATER_THAN);
        assertNegated("findByActiveNotTrue", Operator.TRUE);
    }

    @Test
    void parseNotEqualAndNotNull() {
        final Condition notEqual = MethodNameParser.parse("findByNameNotEqual").conditions().get(0);
        assertEquals("name", notEqual.property());
        assertEquals(Operator.NOT, notEqual.operator());

        final Condition equal = MethodNameParser.parse("findByNameEqual").conditions().get(0);
        assertEquals("name", equal.property());
        assertEquals(Operator.EQUAL, equal.operator());

        final Condition notNull = MethodNameParser.parse("findByNameNotNull").conditions().get(0);
        assertEquals("name", notNull.property());
        assertEquals(Operator.NOT_NULL, notNull.operator());
        assertFalse(notNull.negated());
    }

    @Test
    void parsePropertyNamesEndingInKeywordsWithEntity() {
        // Without the entity the keywords win
        final Condition guessed = MethodNameParser.parse("findByLoggedIn").conditions().get(0);
        assertEquals("logged", guessed.property());
        assertEquals(Operator.IN, guessed.operator());

        // With the entity the existing attribute wins
        final Condition loggedIn = MethodNameParser.parse("findByLoggedIn", Account.class).conditions().get(0);
        assertEquals("loggedIn", loggedIn.property());
        assertEquals(Operator.EQUAL, loggedIn.operator());

        final Condition loggedInNotIn = MethodNameParser.parse("findByLoggedInNotIn", Account.class).conditions().get(0);
        assertEquals("loggedIn", loggedInNotIn.property());
        assertEquals(Operator.IN, loggedInNotIn.operator());
        assertTrue(loggedInNotIn.negated());

        final Condition forgotNot = MethodNameParser.parse("findByForgotNot", Account.class).conditions().get(0);
        assertEquals("forgotNot", forgotNot.property());
        assertEquals(Operator.EQUAL, forgotNot.operator());

        final Condition forgotNotNot = MethodNameParser.parse("findByForgotNotNot", Account.class).conditions().get(0);
        assertEquals("forgotNot", forgotNotNot.property());
        assertEquals(Operator.NOT, forgotNotNot.operator());

        // A getter in a superclass counts as an attribute too
        final Condition inherited = MethodNameParser.parse("findByCreatedBetween", Account.class).conditions().get(0);
        assertEquals("created", inherited.property());
        assertEquals(Operator.BETWEEN, inherited.operator());

        // An unknown attribute falls back to the keyword reading
        final Condition unknown = MethodNameParser.parse("findByOtherIgnoreCase", Account.class).conditions().get(0);
        assertEquals("other", unknown.property());
        assertTrue(unknown.ignoreCase());
    }

    private static void assertNegated(final String methodName, final Operator operator) {
        final Condition c = MethodNameParser.parse(methodName).conditions().get(0);
        assertEquals(operator, c.operator(), methodName);
        assertTrue(c.negated(), methodName);
        assertFalse(c.ignoreCase(), methodName);
    }

    public static class Auditable {
        private long createdMillis;

        public long getCreated() {
            return createdMillis;
        }
    }

    public static class Account extends Auditable {
        private String name;
        private boolean loggedIn;
        private String forgotNot;
    }
}
