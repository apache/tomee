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
import jakarta.data.Limit;
import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.exceptions.DataException;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.Task;
import org.apache.openejb.data.test.repo.TaskRepository;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * {@code @OrderBy} on {@code @Query} methods for every return type, ordinal parameters bound by the position of the
 * method parameter, {@code PageRequest.requestTotal()} and the conversion of numeric results to array component
 * types.
 */
@RunWith(ApplicationComposer.class)
public class QuerySortingTest {

    @Inject
    private TaskRepository repo;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {TaskRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("task-unit");
        unit.setJtaDataSource("taskDatabase");
        unit.setNonJtaDataSource("taskDatabaseUnmanaged");
        unit.getClazz().add(Task.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("taskDatabase", "new://Resource?type=DataSource");
        p.put("taskDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("taskDatabase.JdbcUrl", "jdbc:hsqldb:mem:taskdb-query-sorting");
        return p;
    }

    private void seedTasks() {
        em.persist(new Task("alpha", "x", 2, false));
        em.persist(new Task("Beta", "x", 2, true));
        em.persist(new Task("gamma", "y", 1, false));
        em.persist(new Task("Delta", "x", 1, false));
        em.persist(new Task("epsilon", "y", 3, true));
        em.flush();
    }

    private static List<String> titles(final List<Task> tasks) {
        return tasks.stream().map(Task::getTitle).toList();
    }

    @Test
    public void testOrderByOnQueryForEveryReturnType() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final List<String> expected = List.of("alpha", "Delta", "gamma");
            assertEquals(expected, titles(repo.incomplete()));
            assertEquals(expected, titles(repo.incompleteStream().toList()));
            assertEquals(expected, titles(Arrays.asList(repo.incompleteArray())));
            assertEquals("alpha", repo.mostImportantIncomplete(Limit.of(1)).orElseThrow().getTitle());
            assertEquals("gamma", repo.leastImportantIncomplete(Limit.of(1)).getTitle());
            assertEquals(List.of("Delta", "alpha", "gamma"), repo.incompleteTitles());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testOrderByOnQueryComesBeforeDynamicSorts() throws Exception {
        utx.begin();
        try {
            seedTasks();
            em.persist(new Task("alpha", "z", 2, false));
            em.flush();
            final List<Task> tasks = repo.incomplete(Sort.desc("description"));
            assertEquals(List.of("alpha", "alpha", "Delta", "gamma"), titles(tasks));
            assertEquals(List.of("z", "x"), tasks.subList(0, 2).stream().map(Task::getDescription).toList());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testOrderByOnQueryWithOrderByClauseIsRejected() throws Exception {
        utx.begin();
        try {
            assertThrows(UnsupportedOperationException.class, () -> repo.orderByTwice());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryPageWithOrderByAndOrdinalAfterPageRequest() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Page<Task> first = repo.describedAsPage(PageRequest.ofSize(2), "x");
            assertEquals(List.of("Beta", "Delta"), titles(first.content()));
            assertTrue(first.hasTotals());
            assertEquals(3, first.totalElements());

            final Page<Task> withoutTotal = repo.describedAsPage(PageRequest.ofSize(2).withoutTotal(), "x");
            assertEquals(List.of("Beta", "Delta"), titles(withoutTotal.content()));
            assertFalse(withoutTotal.hasTotals());
            assertEquals(List.of("alpha"),
                titles(repo.describedAsPage(withoutTotal.nextPageRequest(), "x").content()));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testOrdinalParametersFollowTheMethodParameterPosition() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("Beta", "Delta", "alpha", "gamma"),
                titles(repo.priorityWithin(Sort.asc("title"), 1, Limit.of(10), 2)));
            assertEquals(List.of("epsilon"), titles(repo.priorityWithin(Sort.asc("title"), 3, Limit.of(10), 3)));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindPageWithoutTotal() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Page<Task> page = repo.pageWithDescription("x", PageRequest.ofSize(2).withoutTotal(),
                Sort.asc("title"));
            assertEquals(List.of("Beta", "Delta"), titles(page.content()));
            assertFalse(page.hasTotals());
            assertTrue(page.hasNext());
            assertThrows(IllegalStateException.class, page::totalElements);

            assertTrue(repo.pageWithDescription("x", PageRequest.ofSize(2), Sort.asc("title")).hasTotals());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testDerivedAndFindAllPageWithoutTotal() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Page<Task> derived = repo.findByCompletedFalse(PageRequest.ofSize(2).withoutTotal(),
                Order.by(Sort.asc("title")));
            assertEquals(List.of("Delta", "alpha"), titles(derived.content()));
            assertFalse(derived.hasTotals());

            final Page<Task> all = repo.findAll(PageRequest.ofSize(2).withoutTotal(), Order.by(Sort.asc("title")));
            assertEquals(List.of("Beta", "Delta"), titles(all.content()));
            assertFalse(all.hasTotals());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testNumericResultsAreConvertedToTheArrayComponentType() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertArrayEquals(new int[]{2, 2, 1}, repo.countsByPriority());
            assertThrows(DataException.class, () -> repo.titlesAsNumbers());
        } finally {
            utx.rollback();
        }
    }
}
