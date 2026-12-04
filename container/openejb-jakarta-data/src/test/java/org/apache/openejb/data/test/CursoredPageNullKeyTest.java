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
import org.apache.openejb.data.test.entity.Product;
import org.apache.openejb.data.test.repo.ProductPages;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Cursor-based pagination over sort keys with {@code null} values. HSQLDB sorts {@code null} first in ascending
 * order, while the pagination places it as if it were the greatest value, so every page boundary is checked
 * against that order, in both directions. The database dictionary rejects {@code NULLS FIRST} and
 * {@code NULLS LAST}, which not every database supports, so the queries must place {@code null} without them.
 */
@RunWith(ApplicationComposer.class)
public class CursoredPageNullKeyTest {

    @Inject
    private ProductPages products;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {ProductPages.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("product-page-unit");
        unit.setJtaDataSource("productPageDatabase");
        unit.setNonJtaDataSource("productPageDatabaseUnmanaged");
        unit.getClazz().add(Product.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        unit.setProperty("openjpa.jdbc.DBDictionary", NoNullsPrecedenceDictionary.class.getName());
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("productPageDatabase", "new://Resource?type=DataSource");
        p.put("productPageDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("productPageDatabase.JdbcUrl", "jdbc:hsqldb:mem:productdb-cursored-null-key");
        return p;
    }

    private void seed() {
        em.persist(new Product("P01", "apple", 1.0));
        em.persist(new Product("P02", null, 2.0));
        em.persist(new Product("P03", "banana", null));
        em.persist(new Product("P04", null, null));
        em.persist(new Product("P05", "cherry", 1.0));
        em.persist(new Product("P06", "apple", null));
        em.persist(new Product("P07", null, 1.0));
        em.persist(new Product("P08", "banana", 3.0));
        em.persist(new Product("P09", "date", 2.0));
        em.flush();
    }

    private static List<String> ids(final CursoredPage<Product> page) {
        return page.stream().map(Product::getProductNum).toList();
    }

    /**
     * Reads every page forward from the first one and then backward from the last one, for each page size,
     * and checks that no result is missed or repeated.
     */
    private static void assertPages(final List<String> expected,
                                    final Function<PageRequest, CursoredPage<Product>> query) {
        for (int size = 1; size <= expected.size() + 1; size++) {
            final List<List<String>> forward = new ArrayList<>();
            CursoredPage<Product> page = query.apply(PageRequest.ofSize(size));
            forward.add(ids(page));
            while (page.hasNext()) {
                page = query.apply(page.nextPageRequest());
                if (page.hasContent()) {
                    forward.add(ids(page));
                }
            }
            assertEquals("page size " + size, expected, forward.stream().flatMap(List::stream).toList());

            final List<List<String>> backward = new ArrayList<>();
            backward.add(ids(page));
            while (page.hasPrevious()) {
                page = query.apply(page.previousPageRequest());
                if (page.hasContent()) {
                    backward.add(ids(page));
                }
            }
            Collections.reverse(backward);
            assertEquals("page size " + size, forward, backward);
        }
    }

    private void assertPage(final CursoredPage<Product> page, final List<String> expected,
                            final boolean hasPrevious, final boolean hasNext) {
        assertEquals(expected, ids(page));
        assertEquals("has previous page of " + expected, hasPrevious, page.hasPrevious());
        assertEquals("has next page of " + expected, hasNext, page.hasNext());
    }

    @Test
    public void testAscendingNullsOnLastPage() throws Exception {
        utx.begin();
        try {
            seed();
            // 1.0: P01 P05 P07, 2.0: P02 P09, 3.0: P08, null: P03 P04 P06
            final Order<Product> order = Order.by(Sort.asc("price"), Sort.asc("productNum"));
            CursoredPage<Product> page = products.findByProductNumLike("P%", order, PageRequest.ofSize(3));
            assertPage(page, List.of("P01", "P05", "P07"), false, true);
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P02", "P09", "P08"), true, true);
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P03", "P04", "P06"), true, false);

            // back from the null values to the values before them
            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P02", "P09", "P08"), true, true);
            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P01", "P05", "P07"), false, true);
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testDescendingNullsOnFirstPage() throws Exception {
        utx.begin();
        try {
            seed();
            // null: P03 P04 P06, 3.0: P08, 2.0: P02 P09, 1.0: P01 P05 P07
            final Order<Product> order = Order.by(Sort.desc("price"), Sort.asc("productNum"));
            CursoredPage<Product> page = products.findByProductNumLike("P%", order, PageRequest.ofSize(2));
            assertPage(page, List.of("P03", "P04"), false, true);
            // the null values continue on the next page and are followed by the greatest value
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P06", "P08"), true, true);
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P02", "P09"), true, true);
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P01", "P05"), true, true);
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertPage(page, List.of("P07"), true, false);

            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P01", "P05"), true, true);
            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P02", "P09"), true, true);
            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P06", "P08"), true, true);
            page = products.findByProductNumLike("P%", order, page.previousPageRequest());
            assertPage(page, List.of("P03", "P04"), false, true);
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseKeyWithNullsBothDirections() throws Exception {
        utx.begin();
        try {
            seed();
            em.persist(new Product("P10", "Banana", 0.5));
            em.flush();
            // ignoring case: apple P01 P06, banana P03 P08 P10, cherry P05, date P09, null P02 P04 P07
            final Order<Product> ascending = Order.by(Sort.ascIgnoreCase("name"), Sort.asc("productNum"));
            CursoredPage<Product> page = products.findByProductNumLike("P%", ascending, PageRequest.ofSize(4));
            assertPage(page, List.of("P01", "P06", "P03", "P08"), false, true);
            page = products.findByProductNumLike("P%", ascending, page.nextPageRequest());
            assertPage(page, List.of("P10", "P05", "P09", "P02"), true, true);
            page = products.findByProductNumLike("P%", ascending, page.nextPageRequest());
            assertPage(page, List.of("P04", "P07"), true, false);
            page = products.findByProductNumLike("P%", ascending, page.previousPageRequest());
            assertPage(page, List.of("P10", "P05", "P09", "P02"), true, true);

            final Order<Product> descending = Order.by(Sort.descIgnoreCase("name"), Sort.desc("productNum"));
            page = products.findByProductNumLike("P%", descending, PageRequest.ofSize(4));
            assertPage(page, List.of("P07", "P04", "P02", "P09"), false, true);
            page = products.findByProductNumLike("P%", descending, page.nextPageRequest());
            assertPage(page, List.of("P05", "P10", "P08", "P03"), true, true);
            page = products.findByProductNumLike("P%", descending, page.nextPageRequest());
            assertPage(page, List.of("P06", "P01"), true, false);
            page = products.findByProductNumLike("P%", descending, page.previousPageRequest());
            assertPage(page, List.of("P05", "P10", "P08", "P03"), true, true);
            page = products.findByProductNumLike("P%", descending, page.previousPageRequest());
            assertPage(page, List.of("P07", "P04", "P02", "P09"), false, true);
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testAscendingKeyWithNulls() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<Product> order = Order.by(Sort.asc("name"), Sort.asc("productNum"));
            assertPages(List.of("P01", "P06", "P03", "P08", "P05", "P09", "P02", "P04", "P07"),
                request -> products.findByProductNumLike("P%", order, request));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testDescendingAndCompositeKeysWithNulls() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<Product> order = Order.by(Sort.desc("name"), Sort.asc("price"), Sort.desc("productNum"));
            assertPages(List.of("P07", "P02", "P04", "P09", "P05", "P08", "P03", "P01", "P06"),
                request -> products.findByProductNumLike("P%", order, request));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryWithOrdinalParameterAndTwoNullableKeys() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<Product> order = Order.by(Sort.asc("price"), Sort.ascIgnoreCase("name"), Sort.asc("productNum"));
            assertPages(List.of("P01", "P05", "P07", "P09", "P02", "P06", "P03", "P04"),
                request -> products.cheaperThan(2.5, order, request));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testExplicitCursorWithNullValues() throws Exception {
        utx.begin();
        try {
            seed();
            final Order<Product> order = Order.by(Sort.asc("name"), Sort.asc("price"), Sort.asc("productNum"));
            // ascending: apple 1.0 P01, apple null P06, banana 3.0 P08, banana null P03, cherry P05, date P09,
            // null 1.0 P07, null 2.0 P02, null null P04
            CursoredPage<Product> page = products.findByProductNumLike("P%", order,
                PageRequest.ofSize(3).afterCursor(PageRequest.Cursor.forKey("banana", null, "P03")));
            assertEquals(List.of("P05", "P09", "P07"), ids(page));

            page = products.findByProductNumLike("P%", order,
                PageRequest.ofSize(3).beforeCursor(PageRequest.Cursor.forKey(null, null, "P04")));
            assertEquals(List.of("P09", "P07", "P02"), ids(page));

            page = products.findByProductNumLike("P%", order,
                PageRequest.ofSize(3).afterCursor(PageRequest.Cursor.forKey(null, null, "P04")));
            assertFalse(page.hasContent());

            // a result added after the first page that sorts after the cursor because of its null name
            page = products.findByProductNumLike("P%", order, PageRequest.ofSize(5));
            assertEquals(List.of("P01", "P06", "P08", "P03", "P05"), ids(page));
            em.persist(new Product("P10", null, 0.5));
            em.flush();
            page = products.findByProductNumLike("P%", order, page.nextPageRequest());
            assertEquals(List.of("P09", "P10", "P07", "P02", "P04"), ids(page));
            assertTrue(page.hasPrevious());
        } finally {
            utx.rollback();
        }
    }
}
