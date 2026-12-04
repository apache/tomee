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

import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;

/**
 * A static sort (OrderBy in the method name, {@code @OrderBy}, the ORDER BY of a {@code @Query})
 * comes first and the Sort, Order and Sort... parameters are appended after it.
 */
@RunWith(ApplicationComposer.class)
public class StaticAndDynamicSortTest {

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
        p.put("taskDatabase.JdbcUrl", "jdbc:hsqldb:mem:taskdb-static-dynamic-sort");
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

    private static List<String> titles(final Stream<Task> tasks) {
        return tasks.map(Task::getTitle).toList();
    }

    @Test
    public void testMethodNameOrderByHasPrecedenceOverOrder() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("Delta", "gamma", "alpha"),
                titles(repo.findByCompletedFalseOrderByPriorityAsc(Order.by(Sort.asc("title")))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testMethodNameOrderByHasPrecedenceOverPageRequestSorts() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Order<Task> order = Order.by(Sort.desc("priority"), Sort.asc("title"));
            final Page<Task> first = repo.findByCompletedFalseOrderByCompletedAsc(PageRequest.ofSize(2), order);
            assertEquals(List.of("alpha", "Delta"), titles(first.content()));
            assertEquals(3, first.totalElements());

            final Page<Task> second = repo.findByCompletedFalseOrderByCompletedAsc(first.nextPageRequest(), order);
            assertEquals(List.of("gamma"), titles(second.content()));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testVarargsSorts() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("Beta", "alpha", "Delta", "gamma"),
                titles(repo.findByPriorityLessThanEqual(2, Sort.desc("priority"), Sort.asc("title"))));
            assertEquals(4, repo.findByPriorityLessThanEqual(2).size());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseSort() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("Beta", "Delta", "alpha", "epsilon", "gamma"),
                titles(repo.findByPriorityLessThanEqual(3, Sort.asc("title"))));
            assertEquals(List.of("alpha", "Beta", "Delta", "epsilon", "gamma"),
                titles(repo.findByPriorityLessThanEqual(3, Sort.ascIgnoreCase("title"))));
            assertEquals(List.of("gamma", "epsilon", "Delta", "Beta", "alpha"),
                titles(repo.findByPriorityLessThanEqual(3, Sort.descIgnoreCase("title"))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindAllWithPageRequestAndOrder() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Page<Task> page = repo.findAll(PageRequest.ofSize(2),
                Order.by(Sort.desc("priority"), Sort.desc("title")));
            assertEquals(List.of("epsilon", "alpha"), titles(page.content()));
            assertEquals(5, page.totalElements());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindAnnotationOrderByHasPrecedenceOverOrder() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("alpha", "Delta", "Beta"),
                titles(repo.withDescription("x", Order.by(Sort.desc("priority")))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindAnnotationPageWithVarargsSorts() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final Page<Task> page = repo.pageWithDescription("x", PageRequest.ofSize(2),
                Sort.asc("priority"), Sort.descIgnoreCase("title"));
            assertEquals(List.of("Delta", "Beta"), titles(page.content()));
            assertEquals(3, page.totalElements());
            assertEquals(2, page.totalPages());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testQueryOrderByHasPrecedenceOverSorts() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("Beta", "Delta", "alpha", "gamma"), titles(repo.upToPriority(2, Sort.asc("title"))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testJdqlQueryWithOrder() throws Exception {
        utx.begin();
        try {
            seedTasks();
            assertEquals(List.of("epsilon", "gamma"), titles(repo.describedAs("y", Order.by(Sort.desc("priority")))));
        } finally {
            utx.rollback();
        }
    }
}
