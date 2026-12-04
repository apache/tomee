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
import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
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
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(ApplicationComposer.class)
public class QueryOperatorTest {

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
        p.put("taskDatabase.JdbcUrl", "jdbc:hsqldb:mem:taskdb-operators");
        return p;
    }

    private void seedTasks() {
        em.persist(new Task("Fix login bug", "Login page error", 3, false));
        em.persist(new Task("Fix logout bug", "Logout page error", 2, true));
        em.persist(new Task("Add feature X", "New feature", 5, false));
        em.persist(new Task("Add feature Y", "New feature", 1, false));
        em.persist(new Task("Refactor service", "Cleanup code", 4, true));
        em.flush();
    }

    @Test
    public void testStartsWith() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByTitleStartsWith("Fix");
            assertEquals(2, result.size());
            assertTrue(result.stream().allMatch(t -> t.getTitle().startsWith("Fix")));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testEndsWith() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByTitleEndsWith("bug");
            assertEquals(2, result.size());
            assertTrue(result.stream().allMatch(t -> t.getTitle().endsWith("bug")));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testBetween() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByPriorityBetween(2, 4);
            assertEquals(3, result.size());
            assertTrue(result.stream().allMatch(t -> t.getPriority() >= 2 && t.getPriority() <= 4));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIn() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByPriorityIn(List.of(1, 3, 5));
            assertEquals(3, result.size());
            assertTrue(result.stream().allMatch(t ->
                    t.getPriority() == 1 || t.getPriority() == 3 || t.getPriority() == 5));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testOrConnector() throws Exception {
        utx.begin();
        try {
            seedTasks();

            // completed=true OR priority > 4
            final List<Task> result = repo.findByCompletedTrueOrPriorityGreaterThan(4);
            // completed=true: "Fix logout bug"(p2), "Refactor service"(p4) = 2
            // priority > 4: "Add feature X"(p5) = 1
            // union = 3
            assertEquals(3, result.size());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testTrue() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByCompletedTrue();
            assertEquals(2, result.size());
            assertTrue(result.stream().allMatch(Task::isCompleted));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFalse() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByCompletedFalse();
            assertEquals(3, result.size());
            assertTrue(result.stream().noneMatch(Task::isCompleted));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testNot() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByTitleNot("Fix login bug");
            assertEquals(4, result.size());
            assertTrue(result.stream().noneMatch(t -> "Fix login bug".equals(t.getTitle())));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testStartsWithAndFalse() throws Exception {
        utx.begin();
        try {
            seedTasks();

            // title starts with "Fix" AND completed=false
            final List<Task> result = repo.findByTitleStartsWithAndCompletedFalse("Fix");
            assertEquals(1, result.size());
            assertEquals("Fix login bug", result.get(0).getTitle());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testMultipleOrderClauses() throws Exception {
        utx.begin();
        try {
            seedTasks();

            // completed=false, order by priority DESC then title ASC
            final List<Task> result = repo.findByCompletedFalseOrderByPriorityDescTitleAsc();
            assertEquals(3, result.size());
            // priority 5 -> "Add feature X", priority 3 -> "Fix login bug", priority 1 -> "Add feature Y"
            assertEquals("Add feature X", result.get(0).getTitle());
            assertEquals("Fix login bug", result.get(1).getTitle());
            assertEquals("Add feature Y", result.get(2).getTitle());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testStartsWithNoMatch() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByTitleStartsWith("ZZZ");
            assertTrue(result.isEmpty());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testBetweenSingleMatch() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByPriorityBetween(5, 5);
            assertEquals(1, result.size());
            assertEquals(5, result.get(0).getPriority());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testInEmptyList() throws Exception {
        utx.begin();
        try {
            seedTasks();

            final List<Task> result = repo.findByPriorityIn(List.of());
            assertTrue(result.isEmpty());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testEmptyInWithOtherConditionsCountExistsAndPages() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(0L, repo.countByPriorityIn(List.of()));
            assertEquals(0L, repo.countByTitleIgnoreCaseIn(List.of()));
            assertFalse(repo.existsByTitleIgnoreCaseIn(List.of()));
            assertEquals(0L, repo.findByTitleIgnoreCaseInOrderByPriorityAsc(List.of(), PageRequest.ofSize(2))
                .totalElements());
            assertEquals(Set.of(), priorities(repo.findByTitleIgnoreCaseInAndPriorityGreaterThan(List.of(), 0)));
            // the other side of an Or still applies
            assertEquals(Set.of(4), priorities(repo.findByPriorityInOrTitle(List.of(), "Refactor service")));
            assertEquals(Set.of(2), priorities(repo.findByTitleIgnoreCaseInOrPriority(List.of(), 2)));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindFirst() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals("Add feature X", repo.findFirstByCompletedFalseOrderByPriorityDesc().getTitle());

            final List<Task> two = repo.findFirst2ByCompletedFalseOrderByPriorityAsc();
            assertEquals(List.of("Add feature Y", "Fix login bug"), titles(two));

            assertEquals("Fix logout bug",
                repo.findFirstByTitleStartsWith("Fix", Sort.asc("priority")).orElseThrow().getTitle());
            assertTrue(repo.findFirstByTitleStartsWith("ZZZ", Sort.asc("priority")).isEmpty());

            assertEquals(List.of("Add feature X", "Refactor service", "Fix login bug"),
                titles(repo.findFirst3OrderByPriorityDesc()));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testFindFirstWithLimitIsRejected() throws Exception {
        utx.begin();
        try {
            assertThrows(UnsupportedOperationException.class, () -> repo.findFirst2ByCompletedFalse(Limit.of(1)));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCase() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(List.of("Fix login bug"), titles(repo.findByTitleIgnoreCase("fix LOGIN Bug")));
            assertEquals(2, repo.findByTitleIgnoreCaseStartsWith("FIX").size());
            assertEquals(Set.of("Add feature X", "Add feature Y", "Fix login bug", "Fix logout bug"),
                new HashSet<>(titles(repo.findByTitleIgnoreCaseBetween("ADD", "FIX LOGOUT BUG"))));
            assertEquals(2L, repo.countByDescriptionIgnoreCaseContains("FEATURE"));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testNegatedOperators() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(Set.of(2, 4), priorities(repo.findByPriorityNotIn(List.of(1, 3, 5))));
            assertEquals(3, repo.findByTitleNotLike("Fix%").size());
            assertEquals(Set.of(1, 5), priorities(repo.findByPriorityNotBetween(2, 4)));
            assertEquals(Set.of(1, 2, 4, 5), priorities(repo.findByPriorityNotEqual(3)));
            assertEquals(Set.of(1, 2), priorities(repo.findByPriorityNotGreaterThan(2)));
            assertEquals(Set.of(1, 3, 5), priorities(repo.findByCompletedNotTrue()));
            assertEquals(Set.of(1, 4, 5), priorities(repo.findByTitleIgnoreCaseNotStartsWith("fix")));
            assertEquals(Set.of(1, 2, 3), priorities(
                repo.findByTitleIgnoreCaseNotIn(List.of("ADD FEATURE X", "refactor SERVICE"))));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseIn() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(Set.of(4), priorities(repo.findByTitleIgnoreCaseIn(List.of("Refactor SERVICE"))));
            assertEquals(Set.of(3, 5), priorities(repo.findByTitleIgnoreCaseIn(List.of("FIX LOGIN BUG", "add feature x"))));
            // the JPQL of the method is cached, the number of comparisons follows each invocation
            assertEquals(Set.of(1, 2, 3), priorities(
                repo.findByTitleIgnoreCaseIn(List.of("fix login bug", "FIX LOGOUT BUG", "add feature y"))));
            assertEquals(Set.of(4), priorities(repo.findByTitleIgnoreCaseIn(List.of("refactor service"))));
            assertEquals(Set.of(), priorities(repo.findByTitleIgnoreCaseIn(List.of("no such title", "other"))));
            assertEquals(Set.of(), priorities(repo.findByTitleIgnoreCaseIn(List.of())));

            // the parameters of the conditions after the expanded one keep their names
            assertEquals(Set.of(3), priorities(repo.findByTitleIgnoreCaseInAndPriorityGreaterThan(
                List.of("FIX LOGIN BUG", "FIX LOGOUT BUG", "ADD FEATURE Y"), 2)));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseNotIn() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(Set.of(1, 2, 3, 5), priorities(repo.findByTitleIgnoreCaseNotIn(List.of("REFACTOR service"))));
            assertEquals(Set.of(1, 4), priorities(
                repo.findByTitleIgnoreCaseNotIn(List.of("fix LOGIN bug", "FIX LOGOUT BUG", "add feature X"))));
            assertThrows(IllegalArgumentException.class, () -> repo.findByTitleIgnoreCaseNotIn(List.of()));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseInCountExistsAndDelete() throws Exception {
        utx.begin();
        try {
            seedTasks();

            assertEquals(1L, repo.countByTitleIgnoreCaseIn(List.of("FIX LOGIN BUG")));
            assertEquals(3L, repo.countByTitleIgnoreCaseIn(List.of("FIX LOGIN BUG", "fix logout bug", "Add Feature X")));
            assertTrue(repo.existsByTitleIgnoreCaseIn(List.of("nothing", "REFACTOR SERVICE")));
            assertFalse(repo.existsByTitleIgnoreCaseIn(List.of("nothing")));

            assertEquals(0L, repo.deleteByTitleIgnoreCaseIn(List.of()));
            assertEquals(2L, repo.deleteByTitleIgnoreCaseIn(List.of("ADD FEATURE X", "add feature y")));
            // a bulk delete bypasses the persistence context, which still holds the deleted tasks
            em.clear();
            assertEquals(3L, repo.countByTitleIgnoreCaseIn(
                List.of("fix login bug", "fix logout bug", "add feature x", "add feature y", "refactor service")));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseInPages() throws Exception {
        utx.begin();
        try {
            seedTasks();
            final List<String> titles = List.of("FIX LOGIN BUG", "fix logout bug", "ADD feature x", "add FEATURE y");

            final Page<Task> page = repo.findByTitleIgnoreCaseInOrderByPriorityAsc(titles, PageRequest.ofSize(3));
            assertEquals(List.of(1, 2, 3), page.content().stream().map(Task::getPriority).toList());
            assertEquals(4L, page.totalElements());

            final CursoredPage<Task> first = repo.findByTitleIgnoreCaseInOrderByPriorityDesc(titles, PageRequest.ofSize(3));
            assertEquals(List.of(5, 3, 2), first.content().stream().map(Task::getPriority).toList());
            assertEquals(4L, first.totalElements());
            final CursoredPage<Task> second = repo.findByTitleIgnoreCaseInOrderByPriorityDesc(titles, first.nextPageRequest());
            assertEquals(List.of(1), second.content().stream().map(Task::getPriority).toList());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testIgnoreCaseInWithNullElement() throws Exception {
        utx.begin();
        try {
            em.persist(new Task(null, "No title", 1, false));
            em.persist(new Task("Alpha", "First", 2, false));
            em.persist(new Task("Beta", "Second", 3, false));
            em.flush();

            // like plain In, a null element matches nothing, not the rows whose title is NULL
            assertEquals(Set.of(2), priorities(repo.findByTitleIn(Arrays.asList(null, "Alpha"))));
            assertEquals(Set.of(2), priorities(repo.findByTitleIgnoreCaseIn(Arrays.asList(null, "ALPHA"))));
            assertEquals(Set.of(), priorities(repo.findByTitleIgnoreCaseIn(Arrays.asList((String) null))));
            assertFalse(repo.existsByTitleIgnoreCaseIn(Arrays.asList(null, "gamma")));
            assertFalse(repo.existsByTitleIgnoreCaseIn(Arrays.asList((String) null)));
            assertEquals(0L, repo.countByTitleIgnoreCaseIn(Arrays.asList((String) null)));
            // a condition that matches nothing leaves the other side of an Or condition in effect
            assertEquals(Set.of(3), priorities(repo.findByTitleIgnoreCaseInOrPriority(Arrays.asList((String) null), 3)));

            // NOT IN with a null element is never true, and a NULL title is never NOT IN
            assertEquals(Set.of(), priorities(repo.findByTitleIgnoreCaseNotIn(Arrays.asList(null, "ALPHA"))));
            assertEquals(Set.of(3), priorities(repo.findByTitleIgnoreCaseNotIn(List.of("ALPHA"))));
            assertEquals(Set.of(1), priorities(repo.findByTitleIgnoreCaseNotInOrPriority(Arrays.asList(null, "ALPHA"), 1)));
            assertEquals(Set.of(1, 3), priorities(repo.findByTitleIgnoreCaseNotInOrPriority(List.of("ALPHA"), 1)));

            assertEquals(0L, repo.deleteByTitleIgnoreCaseIn(Arrays.asList((String) null)));
            assertEquals(1L, repo.deleteByTitleIgnoreCaseIn(Arrays.asList(null, "alpha")));
            em.clear();
            // the task without a title is kept
            assertEquals(Set.of(1, 3), priorities(repo.findAll().toList()));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testContainsStartsWithEndsWithTakePatterns() throws Exception {
        utx.begin();
        try {
            em.persist(new Task("50% off", "Sale", 1, false));
            em.persist(new Task("500 off", "Sale", 2, false));
            em.persist(new Task("a_b", "Underscore", 3, false));
            em.persist(new Task("axb", "No underscore", 4, false));
            em.persist(new Task("Hi! There", "Exclamation mark", 5, false));
            em.persist(new Task("Hi There", "No exclamation mark", 6, false));
            em.flush();

            // the Jakarta Data 1.0 addendum: the value can be a pattern, _ and % are its wildcards
            assertEquals(Set.of(1, 2), priorities(repo.findByTitleContains("0%")));
            assertEquals(Set.of(1, 2, 3, 4, 5, 6), priorities(repo.findByTitleContains("_")));
            assertEquals(Set.of(5), priorities(repo.findByTitleContains("i! T")));
            assertEquals(Set.of(3, 4), priorities(repo.findByTitleStartsWith("a_")));
            assertEquals(Set.of(1, 2), priorities(repo.findByTitleStartsWith("50%")));
            assertEquals(Set.of(3, 4), priorities(repo.findByTitleEndsWith("_b")));
            assertEquals(Set.of(1, 2), priorities(repo.findByTitleEndsWith("% off")));
            assertEquals(Set.of(1, 2, 3, 4, 6), priorities(repo.findByTitleNotContains("_!")));
            assertEquals(Set.of(6), priorities(repo.findByTitleIgnoreCaseContains("HI_T")));
            assertEquals(Set.of(1, 2, 5, 6), priorities(repo.findByTitleIgnoreCaseNotEndsWith("A_B")));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void testLikeKeepsWildcards() throws Exception {
        utx.begin();
        try {
            em.persist(new Task("50% off", "Sale", 1, false));
            em.persist(new Task("500 off", "Sale", 2, false));
            em.persist(new Task("a_b", "Underscore", 3, false));
            em.persist(new Task("axb", "No underscore", 4, false));
            em.flush();

            assertEquals(Set.of(1, 2), priorities(repo.findByTitleLike("50% off")));
            assertEquals(Set.of(3, 4), priorities(repo.findByTitleLike("a_b")));
            assertEquals(Set.of(1, 2), priorities(repo.findByTitleNotLike("a_b")));
        } finally {
            utx.rollback();
        }
    }

    private static List<String> titles(final List<Task> tasks) {
        return tasks.stream().map(Task::getTitle).toList();
    }

    private static Set<Integer> priorities(final List<Task> tasks) {
        return tasks.stream().map(Task::getPriority).collect(Collectors.toSet());
    }
}
