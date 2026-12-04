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

import jakarta.annotation.Resource;
import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.PageRequest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.NaturalNumber;
import org.apache.openejb.data.test.repo.NaturalNumberRepository;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Cursor-based pagination over the numbers 1 to 100, with the scenarios of the Jakarta Data TCK.
 */
@RunWith(ApplicationComposer.class)
public class CursoredPageTest {

    @Inject
    private NaturalNumberRepository numbers;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {NaturalNumberRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("number-unit");
        unit.setJtaDataSource("numberDatabase");
        unit.setNonJtaDataSource("numberDatabaseUnmanaged");
        unit.getClazz().add(NaturalNumber.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("numberDatabase", "new://Resource?type=DataSource");
        p.put("numberDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("numberDatabase.JdbcUrl", "jdbc:hsqldb:mem:numberdb-cursored-page");
        return p;
    }

    private void seed() {
        for (long id = 1; id <= 100; id++) {
            em.persist(new NaturalNumber(id));
        }
        em.flush();
    }

    private static List<Long> ids(final CursoredPage<NaturalNumber> page) {
        return page.stream().map(NaturalNumber::getId).toList();
    }

    @Test
    public void testFirstPageAndNextPagesAfterStaticSort() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<NaturalNumber> order = Order.by(Sort.asc("id"));
            CursoredPage<NaturalNumber> page = numbers
                .findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(4L, 33L, PageRequest.ofSize(8), order);
            assertEquals(List.of(32L, 25L, 26L, 27L, 28L, 29L, 30L, 31L), ids(page));
            assertFalse(page.hasPrevious());
            assertTrue(page.hasNext());
            assertEquals(23, page.totalElements());
            assertEquals(3, page.totalPages());

            page = numbers.findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(4L, 33L,
                page.nextPageRequest(), order);
            assertEquals(List.of(8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L), ids(page));
            assertEquals(2, page.pageRequest().page());
            assertTrue(page.hasPrevious());

            page = numbers.findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(4L, 33L,
                page.nextPageRequest(), order);
            assertEquals(List.of(4L, 5L, 6L, 7L, 2L, 3L, 1L), ids(page));
            assertFalse(page.hasNext());
            assertThrows(NoSuchElementException.class, page::nextPageRequest);
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testWithoutTotal() throws Exception {
        utx.begin();
        try {
            seed();
            CursoredPage<NaturalNumber> slice = numbers.findByFloorOfSquareRootOrderByIdAsc(7L,
                PageRequest.ofSize(6).withoutTotal());
            assertEquals(List.of(49L, 50L, 51L, 52L, 53L, 54L), ids(slice));
            assertFalse(slice.hasTotals());
            assertThrows(IllegalStateException.class, slice::totalElements);

            slice = numbers.findByFloorOfSquareRootOrderByIdAsc(7L, slice.nextPageRequest());
            assertEquals(List.of(55L, 56L, 57L, 58L, 59L, 60L), ids(slice));
            assertFalse(slice.pageRequest().requestTotal());

            slice = numbers.findByFloorOfSquareRootOrderByIdAsc(7L, slice.nextPageRequest());
            assertEquals(List.of(61L, 62L, 63L), ids(slice));
            assertFalse(slice.hasNext());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testAfterAndBeforeCursorOfCompositeKey() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<NaturalNumber> order = Order.by(Sort.asc("floorOfSquareRoot"), Sort.desc("id"));
            // an Integer key for the Short attribute numBitsRequired
            final PageRequest middle7 = PageRequest.afterCursor(PageRequest.Cursor.forKey(5, 5L, 26L), 4L, 7, true);
            final CursoredPage<NaturalNumber> page = numbers
                .findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(6L, 50L, middle7, order);
            assertEquals(List.of(25L, 8L, 15L, 14L, 13L, 12L, 11L), ids(page));
            assertTrue(page.hasPrevious());
            assertEquals(List.of((short) 5, 5L, 25L), page.cursor(0).elements());

            final CursoredPage<NaturalNumber> previous = numbers
                .findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(6L, 50L, page.previousPageRequest(), order);
            assertEquals(List.of(16L, 31L, 30L, 29L, 28L, 27L, 26L), ids(previous));
            assertEquals(3, previous.pageRequest().page());
            assertTrue(previous.hasNext());

            final CursoredPage<NaturalNumber> next = numbers
                .findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(6L, 50L, page.nextPageRequest(), order);
            assertEquals(List.of(10L, 9L, 7L, 6L, 5L, 4L, 3L), ids(next));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testAfterAndBeforeCursorWithoutTotal() throws Exception {
        utx.begin();
        try {
            seed();
            final PageRequest middle9 = PageRequest.afterCursor(PageRequest.Cursor.forKey(6L, 46L), 4L, 9, false);
            final Order<NaturalNumber> order = Order.by(Sort.desc("floorOfSquareRoot"), Sort.asc("id"));
            final CursoredPage<NaturalNumber> slice = numbers.findByNumTypeAndNumBitsRequiredLessThan(
                NaturalNumber.NumberType.COMPOSITE, (short) 7, order, middle9);
            assertEquals(List.of(48L, 25L, 26L, 27L, 28L, 30L, 32L, 33L, 34L), ids(slice));
            assertFalse(slice.hasTotals());

            final CursoredPage<NaturalNumber> previous = numbers.findByNumTypeAndNumBitsRequiredLessThan(
                NaturalNumber.NumberType.COMPOSITE, (short) 7, order, slice.previousPageRequest());
            assertEquals(List.of(63L, 36L, 38L, 39L, 40L, 42L, 44L, 45L, 46L), ids(previous));

            final CursoredPage<NaturalNumber> next = numbers.findByNumTypeAndNumBitsRequiredLessThan(
                NaturalNumber.NumberType.COMPOSITE, (short) 7, order, slice.nextPageRequest());
            assertEquals(List.of(35L, 16L, 18L, 20L, 21L, 22L, 24L, 9L, 10L), ids(next));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testEmptyPages() throws Exception {
        utx.begin();
        try {
            seed();
            final CursoredPage<NaturalNumber> page = numbers
                .findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(1L, 4L, PageRequest.ofPage(1L),
                    Order.by());
            assertFalse(page.hasContent());
            assertFalse(page.hasNext());
            assertFalse(page.hasPrevious());
            assertEquals(0, page.numberOfElements());
            assertThrows(NoSuchElementException.class, page::nextPageRequest);
            assertThrows(NoSuchElementException.class, page::previousPageRequest);

            final CursoredPage<NaturalNumber> slice = numbers.findByFloorOfSquareRootOrderByIdAsc(3L,
                PageRequest.ofSize(33).afterCursor(PageRequest.Cursor.forKey(30L)).withoutTotal());
            assertFalse(slice.hasContent());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIdentifierSortsWithoutSortCriteria() throws Exception {
        utx.begin();
        try {
            seed();
            final CursoredPage<NaturalNumber> first = numbers.findByIdLessThan(11L, PageRequest.ofSize(4));
            assertEquals(List.of(1L, 2L, 3L, 4L), ids(first));
            final CursoredPage<NaturalNumber> second = numbers.findByIdLessThan(11L, first.nextPageRequest());
            assertEquals(List.of(5L, 6L, 7L, 8L), ids(second));
            final CursoredPage<NaturalNumber> third = numbers.findByIdLessThan(11L, second.nextPageRequest());
            assertEquals(List.of(9L, 10L), ids(third));
            assertFalse(third.hasNext());

            final CursoredPage<NaturalNumber> back = numbers.findByIdLessThan(11L, second.previousPageRequest());
            assertEquals(List.of(1L, 2L, 3L, 4L), ids(back));
            assertFalse(back.hasPrevious());
            assertTrue(back.hasNext());
            assertEquals(1, back.pageRequest().page());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testRejectsCursorOfOtherSize() throws Exception {
        utx.begin();
        try {
            seed();
            assertThrows(IllegalArgumentException.class, () -> numbers.findByFloorOfSquareRootOrderByIdAsc(7L,
                PageRequest.ofSize(5).afterCursor(PageRequest.Cursor.forKey(7L, 50L))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryWithDynamicSorts() throws Exception {
        utx.begin();
        try {
            seed();
            final Sort<NaturalNumber> bits = Sort.desc("numBitsRequired");
            final Sort<NaturalNumber> id = Sort.asc("id");
            final CursoredPage<NaturalNumber> page1 = numbers.withBitCountOrOfTypeAndBelow((short) 4,
                NaturalNumber.NumberType.COMPOSITE, 20L, bits, id, PageRequest.ofSize(4));
            assertEquals(List.of(16L, 18L, 8L, 9L), ids(page1));
            assertTrue(page1.hasTotals());
            assertEquals(12, page1.totalElements());
            assertEquals(3, page1.totalPages());

            final CursoredPage<NaturalNumber> page2 = numbers.withBitCountOrOfTypeAndBelow((short) 4,
                NaturalNumber.NumberType.COMPOSITE, 20L, bits, id, page1.nextPageRequest());
            assertEquals(List.of(10L, 11L, 12L, 13L), ids(page2));
            final CursoredPage<NaturalNumber> page3 = numbers.withBitCountOrOfTypeAndBelow((short) 4,
                NaturalNumber.NumberType.COMPOSITE, 20L, bits, id, page2.nextPageRequest());
            assertEquals(List.of(14L, 15L, 4L, 6L), ids(page3));
            assertFalse(page3.hasNext());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryWithOrdinalParametersAndOrderBy() throws Exception {
        utx.begin();
        try {
            seed();
            final CursoredPage<NaturalNumber> first = numbers.between(1L, 20L, PageRequest.ofSize(5));
            assertEquals(List.of(16L, 17L, 18L, 19L, 20L), ids(first));
            assertEquals(4, first.totalPages());
            final CursoredPage<NaturalNumber> second = numbers.between(1L, 20L, first.nextPageRequest());
            assertEquals(List.of(8L, 9L, 10L, 11L, 12L), ids(second));
            final CursoredPage<NaturalNumber> back = numbers.between(1L, 20L, second.previousPageRequest());
            assertEquals(List.of(16L, 17L, 18L, 19L, 20L), ids(back));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryWithOrderByIsRejected() throws Exception {
        utx.begin();
        try {
            seed();
            assertThrows(UnsupportedOperationException.class, () -> numbers.belowSorted(10L, PageRequest.ofSize(5)));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindWithOrderBy() throws Exception {
        utx.begin();
        try {
            seed();
            final CursoredPage<NaturalNumber> first = numbers.ofType(NaturalNumber.NumberType.PRIME, PageRequest.ofSize(4));
            assertEquals(List.of(3L, 2L, 7L, 5L), ids(first));
            assertEquals(25, first.totalElements());
            final CursoredPage<NaturalNumber> second = numbers.ofType(NaturalNumber.NumberType.PRIME,
                first.nextPageRequest());
            assertEquals(List.of(13L, 11L, 23L, 19L), ids(second));
        } finally {
            utx.rollback();
        }
    }
}
