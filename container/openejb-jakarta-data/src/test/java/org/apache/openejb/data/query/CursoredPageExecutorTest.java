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
import jakarta.data.page.PageRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CursoredPageExecutorTest {

    private static final List<Boolean> NOT_NULL = List.of(false, false, false);

    @Test
    void keysetConditionAfterCursor() {
        assertEquals("(e.bits < :cursor0) OR (e.bits = :cursor0 AND e.floor > :cursor1)"
                + " OR (e.bits = :cursor0 AND e.floor = :cursor1 AND e.id < :cursor2)",
            CursoredPageExecutor.keysetCondition("e",
                List.of(Sort.desc("bits"), Sort.asc("floor"), Sort.desc("id")), NOT_NULL, List.of(5, 2, 9), false, 0));
    }

    @Test
    void keysetConditionBeforeCursorReversesComparisons() {
        assertEquals("(e.bits > :cursor0) OR (e.bits = :cursor0 AND e.id < :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("bits"), Sort.asc("id")), NOT_NULL,
                List.of(5, 9), true, 0));
    }

    @Test
    void keysetConditionWithOrdinalParametersAndIgnoreCase() {
        assertEquals("(LOWER(name) > ?3) OR (LOWER(name) = ?3 AND id > ?4)",
            CursoredPageExecutor.keysetCondition(null, List.of(Sort.ascIgnoreCase("name"), Sort.asc("id")),
                NOT_NULL, List.of("x", 1L), false, 3));
    }

    @Test
    void keysetConditionRejectsInvalidProperty() {
        assertThrows(IllegalArgumentException.class,
            () -> CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("id) OR (1=1")), NOT_NULL,
                List.of(1L), false, 0));
    }

    @Test
    void keysetConditionIncludesNullsAfterAscendingValue() {
        // null sorts last in ascending order, so it follows any value of a nullable key
        assertEquals("(e.name > :cursor0) OR (e.name IS NULL) OR (e.name = :cursor0 AND e.id > :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("name"), Sort.asc("id")),
                List.of(true, false), List.of("x", 1L), false, 0));
    }

    @Test
    void keysetConditionExcludesNullsAfterDescendingValue() {
        // null sorts first in descending order, so it precedes any value
        assertEquals("(e.name < :cursor0) OR (e.name = :cursor0 AND e.id > :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("name"), Sort.asc("id")),
                List.of(true, false), List.of("x", 1L), false, 0));
    }

    @Test
    void keysetConditionWithNullCursorValueOfAscendingKey() {
        // nothing is greater than null in the key itself, the next results share the null and have a greater id
        assertEquals("(e.name IS NULL AND e.id > :cursor0)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("name"), Sort.asc("id")),
                List.of(true, false), Arrays.asList(null, 7L), false, 0));
    }

    @Test
    void keysetConditionWithNullCursorValueOfDescendingKey() {
        assertEquals("(e.name IS NOT NULL) OR (e.name IS NULL AND e.id > :cursor0)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("name"), Sort.asc("id")),
                List.of(true, false), Arrays.asList(null, 7L), false, 0));
    }

    @Test
    void keysetConditionBeforeNullCursorValues() {
        // before the cursor the comparisons are reversed: ascending reads backwards from null (the greatest value)
        assertEquals("(e.name IS NOT NULL) OR (e.name IS NULL AND e.rank IS NULL AND e.id < ?2)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("name"), Sort.desc("rank"), Sort.asc("id")),
                List.of(true, true, false), Arrays.asList(null, null, 7L), true, 2));
        // a descending key read backwards includes the nulls after a value and nothing after a null
        assertEquals("(e.name > :cursor0) OR (e.name IS NULL)"
                + " OR (e.name = :cursor0 AND e.rank IS NULL AND e.id < :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("name"), Sort.desc("rank"), Sort.asc("id")),
                List.of(true, true, false), Arrays.asList("x", null, 7L), true, 0));
    }

    @Test
    void keysetConditionTestsNullWithoutLower() {
        // JPQL only allows a path or a parameter before IS NULL
        assertEquals("(e.name IS NOT NULL) OR (e.name IS NULL AND e.id > :cursor0)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.descIgnoreCase("name"), Sort.asc("id")),
                List.of(true, false), Arrays.asList(null, 7L), false, 0));
        assertEquals("(LOWER(e.name) > :cursor0) OR (e.name IS NULL) OR (LOWER(e.name) = :cursor0 AND e.id > :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.ascIgnoreCase("name"), Sort.asc("id")),
                List.of(true, false), List.of("x", 7L), false, 0));
    }

    @Test
    void keysetConditionWithoutFollowingResults() {
        assertNull(CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("name")), List.of(true),
            Arrays.asList((Object) null), false, 0));
        assertNull(CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("name")), List.of(true),
            Arrays.asList((Object) null), true, 0));
    }

    @Test
    void appendSortsPlacesNullsAsGreatestValue() {
        // a null indicator rather than NULLS LAST / NULLS FIRST, which not every database supports
        assertEquals("SELECT e FROM Item e WHERE e.a = 1 ORDER BY CASE WHEN e.name IS NULL THEN 1 ELSE 0 END ASC,"
                + " e.name ASC, CASE WHEN e.nick IS NULL THEN 1 ELSE 0 END DESC, LOWER(e.nick) DESC, e.id DESC",
            CursoredPageExecutor.appendSorts("SELECT e FROM Item e WHERE e.a = 1 ", "e",
                List.of(Sort.asc("name"), Sort.descIgnoreCase("nick"), Sort.desc("id")), List.of(true, true, false)));
        assertEquals("SELECT e FROM Item e ORDER BY CASE WHEN name IS NULL THEN 1 ELSE 0 END DESC, name DESC",
            CursoredPageExecutor.appendSorts("SELECT e FROM Item e", null, List.of(Sort.desc("name")),
                List.of(true)));
    }

    @Test
    void convertsNumbersToAttributeType() {
        assertEquals((short) 5, CursoredPageExecutor.convert(5, Short.class));
        assertEquals(5L, CursoredPageExecutor.convert(5, long.class));
        assertEquals(new BigDecimal("2.5"), CursoredPageExecutor.convert(2.5d, BigDecimal.class));
        assertEquals("x", CursoredPageExecutor.convert("x", Long.class));
        assertEquals(7, CursoredPageExecutor.convert(7, null));
    }

    @Test
    void cursorReadsSortAttributes() {
        final PageRequest.Cursor cursor = CursoredPageExecutor.cursor(new Item(3L, "x", new Item(9L, "y", null)),
            List.of(Sort.asc("name"), Sort.desc("parent.id"), Sort.asc("id")));
        assertEquals(List.of("x", 9L, 3L), cursor.elements());
    }

    @Test
    void restrictAddsConditionToWhereClause() {
        assertEquals("SELECT e FROM Item e WHERE (e.a = 1 OR e.b = 2) AND (e.id > :cursor0)",
            JdqlTranslator.restrict("SELECT e FROM Item e WHERE e.a = 1 OR e.b = 2", "e.id > :cursor0"));
        assertEquals("SELECT e FROM Item e WHERE e.id > :cursor0",
            JdqlTranslator.restrict("SELECT e FROM Item e ", "e.id > :cursor0"));
        assertEquals("SELECT e FROM Item e WHERE (e.id IN (SELECT o.id FROM Other o WHERE o.x = 1)) AND (c)",
            JdqlTranslator.restrict("SELECT e FROM Item e WHERE e.id IN (SELECT o.id FROM Other o WHERE o.x = 1)",
                "c"));
    }

    @Test
    void restrictRejectsOrderBy() {
        assertThrows(UnsupportedOperationException.class,
            () -> JdqlTranslator.restrict("SELECT e FROM Item e WHERE e.a = 1 ORDER BY e.id", "c"));
        assertEquals("SELECT e FROM Item e WHERE (e.order = 'ORDER BY') AND (c)",
            JdqlTranslator.restrict("SELECT e FROM Item e WHERE e.order = 'ORDER BY'", "c"));
    }

    @Test
    void maxOrdinalParameter() {
        assertEquals(0, JdqlTranslator.maxOrdinalParameter("SELECT e FROM Item e WHERE e.a = :a"));
        assertEquals(2, JdqlTranslator.maxOrdinalParameter("SELECT e FROM Item e WHERE e.a BETWEEN ?1 AND ?2"));
        assertEquals(0, JdqlTranslator.maxOrdinalParameter("SELECT e FROM Item e WHERE e.a = '?3'"));
    }

    public static final class Item {
        private final long id;
        private final String name;
        private final Item parent;

        Item(final long id, final String name, final Item parent) {
            this.id = id;
            this.name = name;
            this.parent = parent;
        }

        public long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public Item getParent() {
            return parent;
        }
    }
}
