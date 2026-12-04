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
import jakarta.data.exceptions.EmptyResultException;
import jakarta.data.exceptions.NonUniqueResultException;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.repo.PersonResultRepository;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Optional;
import java.util.Properties;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

/**
 * Single-result and array return types of derived, {@code @Find} and {@code @Query} methods.
 */
@RunWith(ApplicationComposer.class)
public class ResultAdaptationTest {

    @Inject
    private PersonResultRepository repo;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {PersonResultRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("person-unit");
        unit.setJtaDataSource("personDatabase");
        unit.setNonJtaDataSource("personDatabaseUnmanaged");
        unit.getClazz().add(Person.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("personDatabase", "new://Resource?type=DataSource");
        p.put("personDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("personDatabase.JdbcUrl", "jdbc:hsqldb:mem:persondb-results");
        return p;
    }

    private void persistPeople() {
        em.persist(new Person("Alice", 30, "alice@example.com"));
        em.persist(new Person("Alice", 25, "alice2@example.com"));
        em.persist(new Person("Bob", 40, "bob@example.com"));
        em.flush();
    }

    @Test
    public void derivedSingleResult() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals("Bob", repo.findByEmail("bob@example.com").getName());
            assertThrows(EmptyResultException.class, () -> repo.findByEmail("nobody@example.com"));
            assertThrows(NonUniqueResultException.class, () -> repo.findByName("Alice"));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void derivedOptionalResult() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals("Bob", repo.findByAge(40).orElseThrow().getName());
            assertFalse(repo.findByAge(99).isPresent());
            em.persist(new Person("Carol", 40, "carol@example.com"));
            em.flush();
            assertThrows(NonUniqueResultException.class, () -> repo.findByAge(40));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void derivedTypedArray() throws Exception {
        utx.begin();
        try {
            persistPeople();
            final Person[] people = repo.findByNameOrderByAgeAsc("Alice");
            assertEquals(2, people.length);
            assertEquals(25, people[0].getAge());
            assertEquals(30, people[1].getAge());
            assertEquals(0, repo.findByNameOrderByAgeAsc("Nobody").length);
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void findSingleResult() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals("Bob", repo.byEmail("bob@example.com").getName());
            assertThrows(EmptyResultException.class, () -> repo.byEmail("nobody@example.com"));
            assertEquals(Optional.empty(), repo.byName("Nobody"));
            assertEquals(40, repo.byName("Bob").orElseThrow().getAge());
            assertThrows(NonUniqueResultException.class, () -> repo.byName("Alice"));
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void findTypedArray() throws Exception {
        utx.begin();
        try {
            persistPeople();
            final Person[] people = repo.allByName("Alice");
            assertEquals(2, people.length);
            assertEquals(25, people[0].getAge());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void querySingleResult() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertEquals(40, repo.queryByName("Bob").getAge());
            assertThrows(EmptyResultException.class, () -> repo.queryByName("Nobody"));
            assertThrows(NonUniqueResultException.class, () -> repo.queryByName("Alice"));
            assertEquals("Bob", repo.queryByAge(40).orElseThrow().getName());
            assertFalse(repo.queryByAge(99).isPresent());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void queryTypedArrays() throws Exception {
        utx.begin();
        try {
            persistPeople();
            assertArrayEquals(new int[]{25, 30}, repo.queryAgesByName("Alice"));
            assertArrayEquals(new String[]{"Alice", "Bob"}, repo.queryNamesOlderThan(26));
        } finally {
            utx.rollback();
        }
    }
}
