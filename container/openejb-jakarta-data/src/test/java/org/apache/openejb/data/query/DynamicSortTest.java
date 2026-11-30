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
import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.OrderBy;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicSortTest {

    @SuppressWarnings("unused")
    private void unsorted() {
    }

    @OrderBy(value = "priority", descending = true)
    @OrderBy(value = "title", ignoreCase = true)
    @SuppressWarnings("unused")
    private void sorted() {
    }

    private static Method method(final String name) throws NoSuchMethodException {
        return DynamicSortTest.class.getDeclaredMethod(name);
    }

    @Test
    void collectsSortsInParameterOrder() {
        final Sort<?>[] varargs = {Sort.desc("c"), Sort.asc("d")};
        final List<Sort<?>> sorts = CriteriaQueryBuilder.dynamicSorts(new Object[]{
            1L, Sort.asc("a"), Limit.of(3), Order.by(Sort.desc("b")), PageRequest.ofSize(2), varargs});

        assertEquals(List.of("a", "b", "c", "d"), sorts.stream().map(Sort::property).toList());
        assertTrue(sorts.get(0).isAscending());
        assertTrue(sorts.get(1).isDescending());
        assertTrue(sorts.get(2).isDescending());
        assertTrue(sorts.get(3).isAscending());
    }

    @Test
    void collectsNothingWithoutSortParameters() {
        assertTrue(CriteriaQueryBuilder.dynamicSorts(null).isEmpty());
        assertTrue(CriteriaQueryBuilder.dynamicSorts(new Object[]{"x", Limit.of(1)}).isEmpty());
        assertTrue(CriteriaQueryBuilder.dynamicSorts(new Object[]{new Sort<?>[0]}).isEmpty());
    }

    @Test
    void rejectsNullSortInArray() {
        assertThrows(NullPointerException.class,
            () -> CriteriaQueryBuilder.dynamicSorts(new Object[]{new Sort<?>[]{Sort.asc("a"), null}}));
    }

    @Test
    void addsOrderByClause() {
        assertEquals("SELECT e FROM Task e WHERE e.completed = FALSE ORDER BY e.priority DESC, e.title ASC",
            CriteriaQueryBuilder.appendSorts("SELECT e FROM Task e WHERE e.completed = FALSE", "e",
                List.of(Sort.desc("priority"), Sort.asc("title"))));
    }

    @Test
    void appendsAfterStaticOrderBy() {
        assertEquals("SELECT e FROM Task e ORDER BY e.priority ASC, e.title DESC",
            CriteriaQueryBuilder.appendSorts("SELECT e FROM Task e ORDER BY e.priority ASC", "e",
                List.of(Sort.desc("title"))));
        assertEquals("select t from Task t order by t.priority, t.title ASC",
            CriteriaQueryBuilder.appendSorts("select t from Task t order by t.priority ", "t",
                List.of(Sort.asc("title"))));
    }

    @Test
    void ignoresOrderByInStringLiterals() {
        assertFalse(CriteriaQueryBuilder.hasOrderBy("SELECT e FROM Task e WHERE e.title = 'order by it'"));
        assertFalse(CriteriaQueryBuilder.hasOrderBy("SELECT e FROM Task e WHERE e.title = 'it''s ORDER BY'"));
        assertTrue(CriteriaQueryBuilder.hasOrderBy("SELECT e FROM Task e WHERE e.title = 'x' Order  By e.id"));
        assertFalse(CriteriaQueryBuilder.hasOrderBy("SELECT e FROM Task e WHERE e.recorder = 1"));
    }

    @Test
    void lowerCasesIgnoreCaseSorts() {
        assertEquals("SELECT e FROM Task e ORDER BY LOWER(e.title) ASC, LOWER(e.description) DESC",
            CriteriaQueryBuilder.appendSorts("SELECT e FROM Task e", "e",
                List.of(Sort.ascIgnoreCase("title"), Sort.descIgnoreCase("description"))));
    }

    @Test
    void leavesPropertiesUnqualifiedWithoutAlias() {
        assertEquals("SELECT id FROM Task ORDER BY id DESC",
            CriteriaQueryBuilder.appendSorts("SELECT id FROM Task", null, List.of(Sort.desc("id"))));
    }

    @Test
    void validatesDynamicSortProperties() {
        assertThrows(IllegalArgumentException.class, () -> CriteriaQueryBuilder.appendSorts(
            "SELECT e FROM Task e", "e", List.of(Sort.asc("title, e.secret"))));
    }

    @Test
    void sortArrayIsSpecialParameter() {
        assertTrue(CriteriaQueryBuilder.isSpecialParameter(Sort[].class));
        assertTrue(CriteriaQueryBuilder.isSpecialParameter(Sort.class));
        assertTrue(CriteriaQueryBuilder.isSpecialParameter(Order.class));
        assertFalse(CriteriaQueryBuilder.isSpecialParameter(String[].class));
    }

    @Test
    void resolvesQueryAlias() {
        assertEquals("t", AnnotatedQueryExecutor.entityAlias("SELECT t FROM Task t WHERE t.id = 1"));
        assertEquals("t", AnnotatedQueryExecutor.entityAlias("select t.title from Task as t"));
        assertEquals("e", AnnotatedQueryExecutor.entityAlias("SELECT e FROM Task e"));
        assertNull(AnnotatedQueryExecutor.entityAlias("FROM Task WHERE id = 1"));
        assertNull(AnnotatedQueryExecutor.entityAlias("FROM Task ORDER BY id"));
        assertNull(AnnotatedQueryExecutor.entityAlias("SELECT id WHERE id = 1"));
    }

    @Test
    void resolvesQueryAliasOutsideOfLiteralsAndSubqueries() {
        assertEquals("p", AnnotatedQueryExecutor.entityAlias("SELECT CONCAT('from a', p.name) FROM Person p"));
        assertEquals("p", AnnotatedQueryExecutor.entityAlias(
            "SELECT p FROM Person p WHERE p.note <> 'FROM x y' ORDER BY p.id"));
        assertEquals("p", AnnotatedQueryExecutor.entityAlias(
            "SELECT p.name, (SELECT MAX(b.size) FROM Box b) FROM Person p"));
        assertEquals("p", AnnotatedQueryExecutor.entityAlias("SELECT p FROM Person p JOIN p.address a"));
        assertNull(AnnotatedQueryExecutor.entityAlias("SELECT 'from x y' FROM Person WHERE id = 1"));
        assertNull(AnnotatedQueryExecutor.entityAlias("SELECT p.from FROM Person"));
    }

    @Test
    void appliesSortsToQuery() throws Exception {
        assertEquals("SELECT t FROM Task t WHERE t.priority > 1 ORDER BY t.completed, LOWER(t.title) DESC",
            AnnotatedQueryExecutor.applySorts("SELECT t FROM Task t WHERE t.priority > 1 ORDER BY t.completed",
                method("unsorted"), new Object[]{Order.by(Sort.descIgnoreCase("title"))}));
        final Method unsorted = method("unsorted");
        assertThrows(UnsupportedOperationException.class, () -> AnnotatedQueryExecutor.applySorts(
            "DELETE FROM Task t", unsorted, new Object[]{Sort.asc("title")}));
    }

    @Test
    void appliesOrderByAnnotationsBeforeDynamicSorts() throws Exception {
        assertEquals("SELECT t FROM Task t WHERE t.priority > 1 ORDER BY t.priority DESC, LOWER(t.title) ASC",
            AnnotatedQueryExecutor.applySorts("SELECT t FROM Task t WHERE t.priority > 1", method("sorted"),
                new Object[0]));
        assertEquals("SELECT t FROM Task t ORDER BY t.priority DESC, LOWER(t.title) ASC, t.id ASC",
            AnnotatedQueryExecutor.applySorts("SELECT t FROM Task t", method("sorted"),
                new Object[]{Sort.asc("id")}));
        // an ORDER BY inside a string literal is no ORDER BY clause
        assertEquals("SELECT t FROM Task t WHERE t.title <> 'order by' ORDER BY t.priority DESC, LOWER(t.title) ASC",
            AnnotatedQueryExecutor.applySorts("SELECT t FROM Task t WHERE t.title <> 'order by'", method("sorted"),
                null));
    }

    @Test
    void rejectsOrderByAnnotationsOnQueryWithOrderByClause() throws Exception {
        final Method sorted = method("sorted");
        assertThrows(UnsupportedOperationException.class, () -> AnnotatedQueryExecutor.applySorts(
            "SELECT t FROM Task t ORDER BY t.id", sorted, null));
    }

    @Test
    void countsFindQuery() {
        assertEquals("SELECT COUNT(e) FROM Task e WHERE e.description = :p0",
            FindAnnotationExecutor.buildCountJpql(
                "SELECT e FROM Task e WHERE e.description = :p0 ORDER BY e.completed ASC"));
        assertEquals("SELECT COUNT(e) FROM Task e", FindAnnotationExecutor.buildCountJpql("SELECT e FROM Task e"));
    }
}
