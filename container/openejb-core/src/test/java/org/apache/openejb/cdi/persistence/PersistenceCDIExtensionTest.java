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
package org.apache.openejb.cdi.persistence;

import jakarta.ejb.Stateless;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import jakarta.inject.Qualifier;
import jakarta.persistence.Cache;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceUnit;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.SchemaManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.transaction.TransactionScoped;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.jee.jpa.unit.TransactionType;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Jakarta EE 11 Platform, "Jakarta Persistence &amp; CDI Integration": the container makes the
 * beans of each persistence unit available with the {@code <qualifier>}s and {@code <scope>}
 * declared in {@code persistence.xml}.
 */
@RunWith(ApplicationComposer.class)
public class PersistenceCDIExtensionTest {

    @Inject
    private BeanManager beanManager;

    @Inject
    private PersonService service;

    @Inject
    @UnitA
    private EntityManagerFactory qualifiedFactory;

    @PersistenceUnit(unitName = "pcdi-a")
    private EntityManagerFactory referencedFactory;

    @Inject
    @UnitA
    private EntityManager qualifiedEntityManager;

    @Inject
    @UnitA
    private CriteriaBuilder criteriaBuilder;

    @Inject
    @UnitA
    private PersistenceUnitUtil persistenceUnitUtil;

    @Inject
    @UnitA
    private Cache cache;

    @Inject
    @UnitA
    private Metamodel metamodel;

    @Inject
    @UnitA
    private SchemaManager schemaManager;

    @Inject
    private EntityManagerFactory defaultFactory;

    @Inject
    @UnitRl
    private EntityManagerFactory resourceLocalFactory;

    @Module
    public Class<?>[] app() {
        return new Class<?>[]{PersonService.class};
    }

    @Module
    public Persistence persistence() {
        final org.apache.openejb.jee.jpa.unit.PersistenceUnit qualified = unit("pcdi-a");
        qualified.setJtaDataSource("pcdiJta");
        qualified.getQualifier().add(UnitA.class.getName());

        final org.apache.openejb.jee.jpa.unit.PersistenceUnit unqualified = unit("pcdi-b");
        unqualified.setJtaDataSource("pcdiJta");
        unqualified.setScope(RequestScoped.class.getName());

        final org.apache.openejb.jee.jpa.unit.PersistenceUnit resourceLocal = unit("pcdi-rl");
        resourceLocal.setTransactionType(TransactionType.RESOURCE_LOCAL);
        resourceLocal.setNonJtaDataSource("pcdiNonJta");
        resourceLocal.getQualifier().add(UnitRl.class.getName());

        final Persistence persistence = new Persistence(qualified, unqualified, resourceLocal);
        persistence.setVersion("3.2");
        return persistence;
    }

    private org.apache.openejb.jee.jpa.unit.PersistenceUnit unit(final String name) {
        final org.apache.openejb.jee.jpa.unit.PersistenceUnit unit = new org.apache.openejb.jee.jpa.unit.PersistenceUnit(name);
        unit.addClass(Person.class);
        unit.setExcludeUnlistedClasses(true);
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        unit.setProperty("openjpa.RuntimeUnenhancedClasses", "supported");
        return unit;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("pcdiJta", "new://Resource?type=DataSource");
        p.put("pcdiJta.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("pcdiJta.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionTest");
        p.put("pcdiNonJta", "new://Resource?type=DataSource");
        p.put("pcdiNonJta.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("pcdiNonJta.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionTest");
        p.put("pcdiNonJta.JtaManaged", "false");
        return p;
    }

    @Test
    public void entityManagerFactoryIsTheContainerManagedOne() {
        final Bean<?> bean = bean(EntityManagerFactory.class, UnitA.Literal.INSTANCE);
        assertEquals(ApplicationScoped.class, bean.getScope());
        assertEquals("pcdi-a", bean.getName());
        assertTrue(qualifiedFactory.isOpen());
        assertSame(referencedFactory.unwrap(EntityManagerFactory.class), qualifiedFactory.unwrap(EntityManagerFactory.class));
        assertNotNull(qualifiedFactory.getMetamodel().entity(Person.class));
    }

    @Test
    public void namedEntityManagerFactory() {
        final Set<Bean<?>> beans = beanManager.getBeans("pcdi-b");
        assertEquals(1, beans.size());
        assertTrue(beans.iterator().next().getTypes().contains(EntityManagerFactory.class));
    }

    @Test
    public void utilityBeans() {
        for (final Class<?> type : new Class<?>[]{CriteriaBuilder.class, PersistenceUnitUtil.class, Cache.class, Metamodel.class, SchemaManager.class}) {
            assertEquals(type.getName(), Dependent.class, bean(type, UnitA.Literal.INSTANCE).getScope());
        }
        assertNotNull(criteriaBuilder.createQuery(Person.class));
        assertNotNull(metamodel.entity(Person.class));
        assertNotNull(cache);
        assertNotNull(schemaManager);
        assertNotNull(persistenceUnitUtil);
    }

    @Test
    public void entityManagerDefaultsToTransactionScoped() {
        assertEquals(TransactionScoped.class, bean(EntityManager.class, UnitA.Literal.INSTANCE).getScope());
        try {
            qualifiedEntityManager.isOpen();
            fail("no transaction is active, the transaction scope must not be active either");
        } catch (final ContextNotActiveException expected) {
            // ok
        }
    }

    @Test
    public void entityManagerIsContainerManaged() {
        final long id = service.persistThroughCdi("cdi");
        assertEquals("cdi", service.findThroughPersistenceContext(id));
        assertTrue(service.sharesPersistenceContext());
        assertTrue(service.closeIsRejected());
    }

    @Test
    public void unqualifiedUnitUsesDefaultAndDeclaredScope() {
        assertEquals(RequestScoped.class, bean(EntityManager.class, Default.Literal.INSTANCE).getScope());
        assertNotNull(defaultFactory);
        assertEquals("pcdi-b", bean(EntityManagerFactory.class, Default.Literal.INSTANCE).getName());
        assertTrue(service.defaultEntityManagerWorks());
    }

    @Test
    public void resourceLocalUnitHasNoContainerManagedEntityManager() {
        assertTrue(beanManager.getBeans(EntityManager.class, UnitRl.Literal.INSTANCE).isEmpty());
        assertTrue(resourceLocalFactory.isOpen());
        assertEquals("pcdi-rl", bean(EntityManagerFactory.class, UnitRl.Literal.INSTANCE).getName());
    }

    private Bean<?> bean(final Class<?> type, final Annotation qualifier) {
        final Set<Bean<?>> beans = beanManager.getBeans(type, qualifier);
        assertEquals(type.getName() + " " + qualifier, 1, beans.size());
        return beans.iterator().next();
    }

    @Stateless
    public static class PersonService {
        @Inject
        @UnitA
        private EntityManager cdiEntityManager;

        @PersistenceContext(unitName = "pcdi-a")
        private EntityManager persistenceContext;

        @Inject
        private EntityManager defaultEntityManager;

        public long persistThroughCdi(final String name) {
            final Person person = new Person();
            person.setName(name);
            cdiEntityManager.persist(person);
            cdiEntityManager.flush();
            return person.getId();
        }

        @TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
        public String findThroughPersistenceContext(final long id) {
            return persistenceContext.find(Person.class, id).getName();
        }

        public boolean sharesPersistenceContext() {
            final Person person = new Person();
            person.setName("shared");
            cdiEntityManager.persist(person);
            return persistenceContext.contains(person);
        }

        public boolean closeIsRejected() {
            try {
                cdiEntityManager.close();
                return false;
            } catch (final IllegalStateException expected) {
                return true;
            }
        }

        public boolean defaultEntityManagerWorks() {
            final Person person = new Person();
            person.setName("default");
            defaultEntityManager.persist(person);
            defaultEntityManager.flush();
            return defaultEntityManager.contains(person);
        }
    }

    @Entity
    public static class Person {
        @Id
        @GeneratedValue
        private long id;

        private String name;

        public long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    @Qualifier
    @Retention(RetentionPolicy.RUNTIME)
    public @interface UnitA {
        final class Literal extends jakarta.enterprise.util.AnnotationLiteral<UnitA> implements UnitA {
            public static final Literal INSTANCE = new Literal();
        }
    }

    @Qualifier
    @Retention(RetentionPolicy.RUNTIME)
    public @interface UnitRl {
        final class Literal extends jakarta.enterprise.util.AnnotationLiteral<UnitRl> implements UnitRl {
            public static final Literal INSTANCE = new Literal();
        }
    }
}
