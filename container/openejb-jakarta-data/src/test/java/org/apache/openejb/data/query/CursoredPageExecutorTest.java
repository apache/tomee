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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CursoredPageExecutorTest {

    @Test
    void keysetConditionAfterCursor() {
        assertEquals("(e.bits < :cursor0) OR (e.bits = :cursor0 AND e.floor > :cursor1)"
                + " OR (e.bits = :cursor0 AND e.floor = :cursor1 AND e.id < :cursor2)",
            CursoredPageExecutor.keysetCondition("e",
                List.of(Sort.desc("bits"), Sort.asc("floor"), Sort.desc("id")), false, 0));
    }

    @Test
    void keysetConditionBeforeCursorReversesComparisons() {
        assertEquals("(e.bits > :cursor0) OR (e.bits = :cursor0 AND e.id < :cursor1)",
            CursoredPageExecutor.keysetCondition("e", List.of(Sort.desc("bits"), Sort.asc("id")), true, 0));
    }

    @Test
    void keysetConditionWithOrdinalParametersAndIgnoreCase() {
        assertEquals("(LOWER(name) > ?3) OR (LOWER(name) = ?3 AND id > ?4)",
            CursoredPageExecutor.keysetCondition(null, List.of(Sort.ascIgnoreCase("name"), Sort.asc("id")), false, 3));
    }

    @Test
    void keysetConditionRejectsInvalidProperty() {
        assertThrows(IllegalArgumentException.class,
            () -> CursoredPageExecutor.keysetCondition("e", List.of(Sort.asc("id) OR (1=1")), false, 0));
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
