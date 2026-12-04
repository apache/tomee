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
import jakarta.data.Sort;
import jakarta.data.exceptions.EmptyResultException;
import jakarta.data.exceptions.MappingException;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.entity.Task;
import org.apache.openejb.data.test.repo.PersonJdqlRepository;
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
import java.util.Optional;
import java.util.Properties;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * {@code @Query} methods in the abbreviated JDQL syntax: no from clause, no select clause, {@code THIS},
 * a blank query, named parameters bound by parameter name, {@code Page} results, subqueries and update and
 * delete statements.
 */
@RunWith(ApplicationComposer.class)
public class JdqlQueryTest {

    @Inject
    private PersonJdqlRepository repo;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {PersonJdqlRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("person-unit");
        unit.setJtaDataSource("personDatabase");
        unit.setNonJtaDataSource("personDatabaseUnmanaged");
        unit.getClazz().add(Person.class.getName());
        unit.getClazz().add(Task.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("personDatabase", "new://Resource?type=DataSource");
        p.put("personDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("personDatabase.JdbcUrl", "jdbc:hsqldb:mem:persondb-jdql");
        return p;
    }

    private void persistPeople() {
        em.persist(new Person("Alice", 30, "alice@test.com"));
        em.persist(new Person("Bob", 40, "bob@test.com"));
        em.persist(new Person("Charlie", 20, "charlie@test.com"));
        em.persist(new Person("Dave", 50, "name@test.com"));
        em.flush();
    }

    @Test
    public void blankQuerySelectsAllEntities() throws Exception {
        utx.begin();
        try {
            persistPeople();
            final Person[] people = repo.all(Sort.desc("age"));
            assertEquals(List.of("Dave", "Bob", "Alice", "Charlie"),
                Arrays.stream(people).map(Person::getName).toList());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void selectWithoutFrom() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals(List.of("Alice", "Bob", "Dave"), repo.namesOfAgeAtLeast(30));
            assertArrayEquals(new int[]{50, 40, 30, 20}, repo.agesDescending());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void singleValueResults() throws Exception {
        utx.begin();
        try {
            persistPeople();
            em.persist(new Task("open task", "open", 1, false));
            em.persist(new Task("done task", "done", 2, true));
            em.flush();

            assertFalse(repo.taskCompleted("open task"));
            assertTrue(repo.taskCompleted("done task"));
            assertThrows(EmptyResultException.class, () -> repo.taskCompleted("missing task"));
            assertEquals(40, repo.ageOf("Bob"));
            assertThrows(EmptyResultException.class, () -> repo.ageOf("Eve"));
            assertThrows(MappingException.class, () -> repo.nameAsBoolean("Bob"));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void thisKeyword() throws Exception {
        utx.begin();
        try {
            persistPeople();
            // the attribute name inside the string literal stays as it is
            assertEquals(1L, repo.countWithNameInEmail());
            assertEquals(Optional.of("bob@test.com"), repo.emailOf("Bob"));
            assertEquals(Optional.empty(), repo.emailOf("Eve"));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void uncorrelatedSubqueries() throws Exception {
        utx.begin();
        try {
            persistPeople();
            em.persist(new Task("Alice", "open", 35, false));
            em.persist(new Task("Zoe", "done", 45, true));
            em.flush();
            // AVG(age) over all persons (35), not the age of the person itself
            assertEquals(List.of("Bob", "Dave"), repo.namesOlderThanAverage());
            // priority is an attribute of Task only, the completed task does not count
            assertEquals(List.of("Bob", "Dave"), repo.namesOlderThanOpenPriorities());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void correlatedSubqueries() throws Exception {
        utx.begin();
        try {
            persistPeople();
            em.persist(new Task("Alice", "low", 1, false));
            em.persist(new Task("Bob", "high", 5, false));
            em.persist(new Task("Zoe", "high", 9, false));
            em.flush();
            assertEquals(List.of("Alice", "Bob"), repo.namesOfTaskTitles(0));
            assertEquals(List.of("Bob"), repo.namesOfTaskTitles(3));
            assertEquals(List.of("Charlie", "Dave"), repo.namesWithoutTask());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void selfCorrelatedSubquery() throws Exception {
        utx.begin();
        try {
            persistPeople();
            em.persist(new Person("Erin", 40, "erin@test.com"));
            em.flush();
            assertEquals(List.of("Bob", "Erin"), repo.namesSharingTheirAge());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void namedParametersBindByParameterName() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals(List.of("Bob", "Charlie"),
                repo.namedOrYoungerThan("Bob", 25).stream().map(Person::getName).toList());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void fromWithoutSelect() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals(List.of("Alice", "Bob"),
                repo.agedBetween(25, 45).stream().map(Person::getName).toList());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void pageOfQuery() throws Exception {
        utx.begin();
        try {
            persistPeople();
            final Page<String> first = repo.namesPage(20, 50, PageRequest.ofSize(3));
            assertEquals(List.of("Charlie", "Alice", "Bob"), first.content());
            assertEquals(4L, first.totalElements());
            assertEquals(2L, first.totalPages());
            assertTrue(first.hasNext());

            final Page<String> second = repo.namesPage(20, 50, first.nextPageRequest());
            assertEquals(List.of("Dave"), second.content());
            assertFalse(second.hasNext());

            final Page<String> withoutTotal = repo.namesPage(25, 45, PageRequest.ofSize(5).withoutTotal());
            assertEquals(List.of("Alice", "Bob"), withoutTotal.content());
            assertFalse(withoutTotal.hasTotals());
        } finally {
            utx.rollback();
        }
    }

    /**
     * The update and delete statements run in transactions of their own, on committed entities, so that
     * no persistence context holds the entities they change.
     */
    @Test
    public void updateQueries() throws Exception {
        utx.begin();
        persistPeople();
        utx.commit();
        try {
            assertEquals(1, repo.birthday("Alice", 2));
            assertEquals(0, repo.birthday("Eve", 2));
            assertEquals(List.of("Alice", "Bob", "Dave"), repo.namesOfAgeAtLeast(32));

            assertTrue(repo.changeEmail("Bob", "robert@test.com"));
            assertFalse(repo.changeEmail("Eve", "eve@test.com"));
            assertEquals(Optional.of("robert@test.com"), repo.emailOf("Bob"));
        } finally {
            repo.deleteEverything();
        }
    }

    @Test
    public void deleteQueries() throws Exception {
        utx.begin();
        persistPeople();
        utx.commit();
        try {
            assertEquals(2L, repo.deleteOlderThan(35));
            assertEquals(List.of("Alice", "Charlie"),
                Arrays.stream(repo.all(Sort.asc("name"))).map(Person::getName).toList());
        } finally {
            repo.deleteEverything();
        }
        assertEquals(0, repo.all().length);
    }
}
