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
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.UserTransaction;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.repo.PersonRepository;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Properties;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A repository and {@code @PersistenceContext} share the persistence context of a JTA transaction,
 * also now that the container registers an {@code EntityManagerFactory} CDI bean for the unit
 * (Jakarta EE 11 Persistence/CDI integration): the repository must not use that bean's client proxy,
 * which the JtaEntityManagerRegistry would key as another factory.
 */
@RunWith(ApplicationComposer.class)
public class EntityManagerLookupSharedContextTest {

    @Inject
    private PersonRepository personRepository;

    @Inject
    private BeanManager beanManager;

    @PersistenceContext
    private EntityManager em;

    @Resource
    private UserTransaction utx;

    @Module
    @Classes(cdi = true, value = {PersonRepository.class})
    public EjbJar beans() {
        return new EjbJar();
    }

    @Module
    public PersistenceUnit persistence() {
        final PersistenceUnit unit = new PersistenceUnit("person-shared-unit");
        unit.setJtaDataSource("personSharedDatabase");
        unit.setNonJtaDataSource("personSharedDatabaseUnmanaged");
        unit.getClazz().add(Person.class.getName());
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("personSharedDatabase", "new://Resource?type=DataSource");
        p.put("personSharedDatabase.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("personSharedDatabase.JdbcUrl", "jdbc:hsqldb:mem:persondb-shared-context");
        return p;
    }

    @Test
    public void containerRegistersTheFactoryBean() {
        assertFalse(beanManager.getBeans(EntityManagerFactory.class).isEmpty());
    }

    @Test
    public void persistenceContextEntityIsTheRepositoryOne() throws Exception {
        utx.begin();
        try {
            final Person person = new Person("SharedFromEm", 30, "shared-em@test.com");
            em.persist(person);
            em.flush();

            assertSame(person, personRepository.findById(person.getId()).orElseThrow());
        } finally {
            utx.rollback();
        }
    }

    @Test
    public void repositoryEntityIsManagedByThePersistenceContext() throws Exception {
        utx.begin();
        try {
            final Person saved = personRepository.insert(new Person("SharedFromRepo", 31, "shared-repo@test.com"));

            assertTrue(em.contains(saved));
            assertSame(saved, em.find(Person.class, saved.getId()));
        } finally {
            utx.rollback();
        }
    }
}
