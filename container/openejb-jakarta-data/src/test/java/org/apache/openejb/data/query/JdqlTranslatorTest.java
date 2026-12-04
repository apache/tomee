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

import jakarta.data.page.Page;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdqlTranslatorTest {

    @Test
    void collectsOrdinalParametersOutsideOfLiterals() {
        assertEquals(Set.of(2, 4), JdqlTranslator.ordinalParameters(
            "SELECT t FROM Task t WHERE t.priority >= ?2 AND t.title <> '?3' AND t.priority <= ?4"));
        assertEquals(4, JdqlTranslator.maxOrdinalParameter("WHERE a = ?4 AND b = ?1"));
        assertTrue(JdqlTranslator.ordinalParameters("WHERE a = :a").isEmpty());
        assertEquals(0, JdqlTranslator.maxOrdinalParameter("WHERE a = 1"));
    }

    @Test
    void compactsOrdinalParametersWithGaps() {
        assertEquals("WHERE a >= ?1 AND b <> '?3' AND c <= ?2 OR d = ?1",
            JdqlTranslator.compactOrdinals("WHERE a >= ?2 AND b <> '?3' AND c <= ?4 OR d = ?2"));
        assertEquals("WHERE a = ?1 AND b = ?2", JdqlTranslator.compactOrdinals("WHERE a = ?1 AND b = ?2"));
        assertEquals("WHERE a = ?2 AND b = ?1", JdqlTranslator.compactOrdinals("WHERE a = ?2 AND b = ?1"));
        assertEquals("WHERE a = :a", JdqlTranslator.compactOrdinals("WHERE a = :a"));
    }

    private static final Function<String, Set<String>> ATTRIBUTES = name -> Map.of(
        "AsciiCharacter", Set.of("id", "hexadecimal", "isOdd", "thisCharacter", "numericValue"),
        "Box", Set.of("boxIdentifier", "length", "width", "height"),
        "Coordinate", Set.of("id", "x", "y")).getOrDefault(name, Set.of());

    private static String translate(final String jdql) {
        return JdqlTranslator.toJpql(jdql, "AsciiCharacter", ATTRIBUTES);
    }

    @Test
    void blankQuerySelectsTheEntity() {
        assertEquals("SELECT e FROM AsciiCharacter e", translate(" "));
        assertEquals("SELECT e FROM AsciiCharacter e", translate(""));
    }

    @Test
    void selectWithoutFrom() {
        assertEquals("SELECT e.id FROM AsciiCharacter e WHERE e.id >= :inclusiveMin ORDER BY e.id ASC",
            translate("SELECT id WHERE id >= :inclusiveMin ORDER BY id ASC"));
        assertEquals("SELECT e.thisCharacter FROM AsciiCharacter e ORDER BY e.id DESC",
            translate("SELECT thisCharacter ORDER BY id DESC"));
        assertEquals("SELECT e.hexadecimal FROM AsciiCharacter e"
                + " WHERE e.hexadecimal IS NOT NULL AND e.thisCharacter = ?1",
            translate("SELECT hexadecimal WHERE hexadecimal IS NOT NULL AND thisCharacter = ?1"));
    }

    @Test
    void keywordsInAnyCase() {
        assertEquals("SELECT e.thisCharacter FROM AsciiCharacter e where e.hexadecimal like '4_'"
                + " and e.hexadecimal not like '%0' and e.thisCharacter not in ('E', 'G')"
                + " and e.id not between 72 and 78 order by e.id asc",
            translate("select thisCharacter where hexadecimal like '4_' and hexadecimal not like '%0'"
                + " and thisCharacter not in ('E', 'G') and id not between 72 and 78 order by id asc"));
        assertEquals("SELECT e.id FROM AsciiCharacter e Where e.isOdd = false AND (e.id = :id or e.id < :exclusiveMax)"
                + " Order by e.id Desc",
            translate("Select id Where isOdd = false AND (id = :id or id < :exclusiveMax) Order by id Desc"));
    }

    @Test
    void thisKeyword() {
        assertEquals("SELECT COUNT(e) FROM AsciiCharacter e WHERE e.numericValue >= 1",
            translate("SELECT COUNT(THIS) WHERE numericValue >= 1"));
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id = 1", translate("WHERE this.id = 1"));
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.thisCharacter = 'this id'",
            translate("WHERE thisCharacter = 'this id'"));
    }

    @Test
    void leavesLiteralsParametersAndFunctionsAlone() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.hexadecimal = 'it''s id' AND LENGTH(e.id) = :id",
            translate("WHERE hexadecimal = 'it''s id' AND LENGTH(id) = :id"));
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.isOdd = true AND e.id BETWEEN 21 AND ?1 ORDER BY e.id",
            translate("WHERE isOdd = true AND id BETWEEN 21 AND ?1 ORDER BY id"));
    }

    @Test
    void fromWithoutSelect() {
        assertEquals("SELECT e FROM Box e WHERE e.length = 1", translate("FROM Box WHERE length = 1"));
        assertEquals("SELECT e FROM Box e", translate("FROM Box"));
        assertEquals("SELECT e.width FROM Box e ORDER BY e.height", translate("SELECT width FROM Box ORDER BY height"));
        assertEquals("SELECT b FROM Box b WHERE b.length = 1", translate("FROM Box b WHERE b.length = 1"));
        assertEquals("SELECT b FROM Box AS b", translate("FROM Box AS b"));
    }

    @Test
    void jpqlIsUnchanged() {
        final String jpql = "SELECT b.width FROM Box b WHERE b.length = 1 ORDER BY b.height";
        assertEquals(jpql, translate(jpql));
        assertEquals("UPDATE Box b SET b.width = 1", translate("UPDATE Box b SET b.width = 1"));
        assertEquals("DELETE FROM Box b WHERE b.width = 1", translate("DELETE FROM Box b WHERE b.width = 1"));
    }

    @Test
    void updateAndDelete() {
        assertEquals("UPDATE Box e SET e.length = e.length * ?1, e.width = e.width * ?1",
            translate("UPDATE Box SET length = length * ?1, width = width * ?1"));
        assertEquals("UPDATE Coordinate e SET e.x = :newX, e.y = e.y / :yDivisor WHERE e.id = :id",
            translate("UPDATE Coordinate SET x = :newX, y = y / :yDivisor WHERE id = :id"));
        assertEquals("DELETE FROM Box e", translate("DELETE FROM Box"));
        assertEquals("DELETE FROM Box e where e.height > 1", translate("delete from Box where height > 1"));
        assertTrue(JdqlTranslator.isUpdateOrDelete("  update Box e SET e.x = 1"));
        assertTrue(JdqlTranslator.isUpdateOrDelete("DELETE FROM Box"));
        assertFalse(JdqlTranslator.isUpdateOrDelete("SELECT e FROM Box e WHERE e.x = 'DELETE'"));
        assertFalse(JdqlTranslator.isUpdateOrDelete(" "));
    }

    @Test
    void subqueryKeywordsStayInTheirSubquery() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT b.height FROM Box b) ORDER BY e.id",
            translate("WHERE id IN (SELECT b.height FROM Box b) ORDER BY id"));
    }

    @Test
    void subqueryAttributesResolveToTheSubqueryEntity() {
        // the same entity: the average of all entities, not of the outer one
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.numericValue > (SELECT AVG(e1.numericValue)"
                + " FROM AsciiCharacter e1 WHERE e1.isOdd = true)",
            translate("WHERE numericValue > (SELECT AVG(numericValue) FROM AsciiCharacter WHERE isOdd = true)"));
        // another entity
        assertEquals("SELECT e.id FROM AsciiCharacter e WHERE e.id IN (SELECT e1.length FROM Box e1"
                + " WHERE e1.width > :width) ORDER BY e.id",
            translate("SELECT id WHERE id IN (SELECT length FROM Box WHERE width > :width) ORDER BY id"));
        // nested subqueries and sibling subqueries get distinct variables
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT e1.x FROM Coordinate e1"
                + " WHERE e1.y > (SELECT MAX(e2.height) FROM Box e2)) OR e.id = (SELECT MIN(e3.id) FROM Coordinate e3)",
            translate("WHERE id IN (SELECT x FROM Coordinate WHERE y > (SELECT MAX(height) FROM Box))"
                + " OR id = (SELECT MIN(id) FROM Coordinate)"));
    }

    @Test
    void attributesOfTheOuterEntityCorrelateTheSubquery() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE EXISTS (SELECT e1.id FROM Coordinate e1"
                + " WHERE e1.x = e.numericValue AND e1.y <> LENGTH(e.hexadecimal))",
            translate("WHERE EXISTS (SELECT id FROM Coordinate WHERE x = numericValue AND y <> LENGTH(hexadecimal))"));
        // THIS is the innermost entity without an identification variable
        assertEquals("SELECT e FROM AsciiCharacter e WHERE EXISTS (SELECT e1 FROM Box e1 WHERE e1.length = e.id)",
            translate("WHERE EXISTS (SELECT THIS FROM Box WHERE length = id)"));
        // in a subquery with a variable of its own THIS refers to the outer entity
        assertEquals("SELECT e FROM AsciiCharacter e WHERE EXISTS (SELECT c FROM Coordinate c"
                + " WHERE c.x = e.numericValue AND c.id <> e.id)",
            translate("WHERE EXISTS (SELECT c FROM Coordinate c WHERE c.x = numericValue AND c.id <> THIS.id)"));
    }

    @Test
    void subqueryWithItsOwnVariable() {
        // the declared variables stay as they are, bare attributes keep referring to the outer entity
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT b.height FROM Box AS b"
                + " WHERE b.width = 1 AND b.length > e.numericValue)",
            translate("WHERE id IN (SELECT b.height FROM Box AS b WHERE b.width = 1 AND b.length > numericValue)"));
        // an identification variable named like an attribute of the outer entity
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT id.x FROM Coordinate id WHERE id.y = 2)",
            translate("WHERE id IN (SELECT id.x FROM Coordinate id WHERE id.y = 2)"));
        // an attribute both entities have correlates the subquery, also over the same entity
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.hexadecimal IN (SELECT a.hexadecimal"
                + " FROM AsciiCharacter a WHERE a.id <> e.id)",
            translate("WHERE hexadecimal IN (SELECT a.hexadecimal FROM AsciiCharacter a WHERE a.id <> id)"));
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT c.x FROM Coordinate c WHERE c.y = e.id)",
            translate("WHERE id IN (SELECT c.x FROM Coordinate c WHERE c.y = id)"));
    }

    @Test
    void subqueryFromClauseWithJoinsAndSeveralRanges() {
        // join and range variables are declared, the join condition stays as it is
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT c.x FROM Coordinate c JOIN c.box s"
                + " ON s.width = 1 WHERE s.height = e.numericValue)",
            translate("WHERE id IN (SELECT c.x FROM Coordinate c JOIN c.box s ON s.width = 1"
                + " WHERE s.height = numericValue)"));
        // the first range without a variable gets one, the second range keeps its own
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id = (SELECT MAX(e1.height) FROM Box e1, Coordinate c"
                + " WHERE c.x = e1.width AND c.y = e.numericValue)",
            translate("WHERE id = (SELECT MAX(height) FROM Box, Coordinate c WHERE c.x = width"
                + " AND c.y = numericValue)"));
    }

    @Test
    void subqueryJoinPathsAndConditions() {
        final Function<String, Set<String>> attributes = name -> Map.of(
            "Owner", Set.of("id", "name", "age"),
            "Task", Set.of("id", "title", "priority", "owner")).getOrDefault(name, Set.of());
        // a join condition of a subquery with its own variable correlates through the outer entity
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT t FROM Task t JOIN t.owner o ON o.age = e.age"
                + " WHERE t.priority > 1)",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT t FROM Task t JOIN t.owner o ON o.age = age"
                + " WHERE t.priority > 1)", "Owner", attributes));
        // the join path and condition of a subquery without a variable resolve to its generated one
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT 1 FROM Task e1 LEFT JOIN e1.owner o"
                + " ON o.age = COALESCE(e1.priority, e.age) WHERE e1.title = o.name)",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT 1 FROM Task LEFT JOIN owner o"
                + " ON o.age = COALESCE(priority, age) WHERE title = o.name)", "Owner", attributes));
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT 1 FROM Task e1 JOIN e1.owner o WHERE o.name = e.name)",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT 1 FROM Task JOIN THIS.owner o WHERE o.name = name)", "Owner",
                attributes));
    }

    @Test
    void subqueryOverAPathOfAnEnclosingEntity() {
        final Function<String, Set<String>> attributes = name -> Map.of(
            "Owner", Set.of("id", "name", "tasks"),
            "Task", Set.of("id", "title", "priority", "owner")).getOrDefault(name, Set.of());
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT t FROM e.tasks t WHERE t.priority > 3)",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT t FROM THIS.tasks t WHERE t.priority > 3)", "Owner",
                attributes));
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT t FROM e.tasks AS t WHERE t.title = e.name)",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT t FROM tasks AS t WHERE t.title = name)", "Owner",
                attributes));
        // a path of the variable of an enclosing subquery
        assertEquals("SELECT e FROM Owner e WHERE EXISTS (SELECT t FROM Task t WHERE t.owner = e"
                + " AND EXISTS (SELECT x FROM t.owner.tasks x WHERE x.title = e.name))",
            JdqlTranslator.toJpql("WHERE EXISTS (SELECT t FROM Task t WHERE t.owner = THIS"
                + " AND EXISTS (SELECT x FROM t.owner.tasks x WHERE x.title = name))", "Owner", attributes));
    }

    @Test
    void parenthesesThatAreNoSubqueries() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE (e.numericValue + 1) * 2 > (SELECT MAX(e1.height)"
                + " FROM Box e1 WHERE (e1.width - 1) > ABS(e1.length)) AND LENGTH(e.hexadecimal) = (2)",
            translate("WHERE (numericValue + 1) * 2 > (SELECT MAX(height) FROM Box WHERE (width - 1) > ABS(length))"
                + " AND LENGTH(hexadecimal) = (2)"));
    }

    @Test
    void subqueryLeavesLiteralsAndParametersAlone() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT e1.height FROM Box e1"
                + " WHERE e1.boxIdentifier = 'FROM width' AND e1.width = ?1 OR e1.length = :length)",
            translate("WHERE id IN (SELECT height FROM Box WHERE boxIdentifier = 'FROM width' AND width = ?1"
                + " OR length = :length)"));
    }

    @Test
    void generatedVariablesAvoidIdentifiersOfTheQuery() {
        assertEquals("SELECT e FROM AsciiCharacter e WHERE e.id IN (SELECT e2.height FROM Box e2"
                + " WHERE e2.width = 1) OR e.id IN (SELECT e1.x FROM Coordinate e1)",
            translate("WHERE id IN (SELECT height FROM Box WHERE width = 1)"
                + " OR id IN (SELECT e1.x FROM Coordinate e1)"));
    }

    @Test
    void subqueriesOfUpdateAndDelete() {
        assertEquals("UPDATE Box e SET e.width = (SELECT MAX(e1.x) FROM Coordinate e1 WHERE e1.y = e.height)",
            translate("UPDATE Box SET width = (SELECT MAX(x) FROM Coordinate WHERE y = height)"));
        assertEquals("DELETE FROM Box e WHERE e.length IN (SELECT e1.id FROM Coordinate e1)",
            translate("DELETE FROM Box WHERE length IN (SELECT id FROM Coordinate)"));
    }

    @Test
    void namedParameters() {
        assertEquals(List.of("newX", "yDivisor", "id"), List.copyOf(JdqlTranslator.namedParameters(
            "UPDATE Coordinate e SET e.x = :newX, e.y = e.y / :yDivisor WHERE e.id = :id OR e.x = :newX")));
        assertTrue(JdqlTranslator.namedParameters("SELECT e FROM Box e WHERE e.x = ?1 AND e.y = ':no'").isEmpty());
    }

    @Test
    void countQuery() {
        assertEquals("SELECT COUNT(e) FROM AsciiCharacter e WHERE e.isOdd = true AND e.id BETWEEN 21 AND ?1",
            JdqlTranslator.countQuery(
                "SELECT e.id FROM AsciiCharacter e WHERE e.isOdd = true AND e.id BETWEEN 21 AND ?1 ORDER BY e.id ASC"));
        assertEquals("SELECT COUNT(p) from Person AS p", JdqlTranslator.countQuery("select p from Person AS p"));
        assertEquals("SELECT COUNT(DISTINCT p.name) FROM Person p WHERE p.name <> 'order by'",
            JdqlTranslator.countQuery(
                "SELECT DISTINCT p.name FROM Person p WHERE p.name <> 'order by' ORDER BY p.name"));
        assertThrows(UnsupportedOperationException.class, () -> JdqlTranslator.countQuery("DELETE FROM Box e"));
        assertThrows(UnsupportedOperationException.class, () -> JdqlTranslator.countQuery("SELECT x FROM Box"));
    }

    @Test
    void updateCountConversion() {
        assertNull(AnnotatedQueryExecutor.updateCount(void.class, 3));
        assertEquals(3, AnnotatedQueryExecutor.updateCount(int.class, 3));
        assertEquals(3L, AnnotatedQueryExecutor.updateCount(Long.class, 3));
        assertEquals(true, AnnotatedQueryExecutor.updateCount(boolean.class, 3));
        assertEquals(false, AnnotatedQueryExecutor.updateCount(Boolean.class, 0));
        assertThrows(UnsupportedOperationException.class, () -> AnnotatedQueryExecutor.updateCount(String.class, 1));
    }

    interface Results {
        Optional<String> optional();

        Page<Long> page();

        Character[] array();

        long count();

        List<? extends Number> wildcard();
    }

    @Test
    void resultClass() throws Exception {
        assertEquals(String.class, AnnotatedQueryExecutor.resultClass(Results.class.getMethod("optional")));
        assertEquals(Long.class, AnnotatedQueryExecutor.resultClass(Results.class.getMethod("page")));
        assertEquals(Character.class, AnnotatedQueryExecutor.resultClass(Results.class.getMethod("array")));
        assertEquals(long.class, AnnotatedQueryExecutor.resultClass(Results.class.getMethod("count")));
        assertNull(AnnotatedQueryExecutor.resultClass(Results.class.getMethod("wildcard")));
    }
}
