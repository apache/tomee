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
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.entity.Task;
import org.apache.openejb.data.test.repo.PersonLifecycleRepository;
import org.apache.openejb.data.test.repo.PersonTaskRepository;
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
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Repositories without a {@code DataRepository} supertype: the primary entity type comes from the
 * lifecycle methods, and without one each method operates on its own entity type.
 */
@RunWith(ApplicationComposer.class)
public class PrimaryEntityTest {

    @Inject
    private PersonLifecycleRepository people;

    @Inject
    private PersonTaskRepository mixed;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {PersonLifecycleRepository.class, PersonTaskRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("primary-entity-unit");
        unit.setJtaDataSource("primaryEntityDatabase");
        unit.setNonJtaDataSource("primaryEntityDatabaseUnmanaged");
        unit.getClazz().add(Person.class.getName());
        unit.getClazz().add(Task.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("primaryEntityDatabase", "new://Resource?type=DataSource");
        p.put("primaryEntityDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("primaryEntityDatabase.JdbcUrl", "jdbc:hsqldb:mem:primary-entity");
        return p;
    }

    @Test
    public void primaryEntityFromLifecycleMethods() {
        // every repository call runs in its own transaction, as the lifecycle methods commit before the queries
        final Person alice = new Person("Alice", 30, "alice@example.com");
        final Person bob = new Person("Bob", 40, "bob@example.com");
        people.add(List.of(alice, bob));
        final Set<Long> ids = Set.of(alice.getId(), bob.getId());

        assertEquals(2L, people.countByIdIn(ids));
        assertTrue(people.existsByIdIn(ids));
        assertFalse(people.existsByIdIn(Set.of(-1L)));

        final List<Person> older = people.findByAgeGreaterThanOrderByAgeAsc(20);
        assertEquals(2, older.size());
        assertEquals("Alice", older.get(0).getName());

        people.remove(List.of(alice));
        assertEquals(1L, people.countByIdIn(ids));
        assertEquals(1L, people.deleteByName("Bob"));
        assertEquals(0L, people.countByIdIn(ids));
    }

    @Test
    public void entityFromReturnTypeWithoutPrimaryEntity() throws Exception {
        utx.begin();
        try {
            assertNotNull(mixed.add(new Person("Carol", 50, "carol@example.com")).getId());
            final Task[] tasks = mixed.addAll(
                new Task("write", "write the code", 1, true),
                new Task("test", "test the code", 2, true),
                new Task("ship", "ship the code", 2, false));
            assertEquals(3, tasks.length);

            assertEquals("Carol", mixed.withEmail("carol@example.com").orElseThrow().getName());
            assertFalse(mixed.withEmail("nobody@example.com").isPresent());
            assertEquals(50, mixed.findByName("Carol").orElseThrow().getAge());

            assertEquals(2, mixed.tasks(2).size());
            final Task[] completed = mixed.findByCompletedTrueOrderByPriorityAsc();
            assertEquals(2, completed.length);
            assertEquals("write", completed[0].getTitle());
            assertEquals("test", completed[1].getTitle());
        } finally {
            utx.rollback();
        }
    }
}
