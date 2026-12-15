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

import jakarta.enterprise.concurrent.ManagedExecutorDefinition;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.PassivationCapable;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.persistence.Cache;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceUnit;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.transaction.TransactionManager;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.testing.ApplicationComposers;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Deployment-level behaviour of {@link PersistenceCDIExtension}: coexistence with application
 * producers, validation of {@code <qualifier>}/{@code <scope>} and deactivation.
 */
public class PersistenceCDIExtensionDeploymentTest {

    @Test
    public void applicationProducersWin() throws Exception {
        final App app = new App(null, null, null, ProducingBean.class);
        // The producers swap the two units' qualifiers. Only the second unit manages Person.
        final org.apache.openejb.jee.jpa.unit.PersistenceUnit other = new org.apache.openejb.jee.jpa.unit.PersistenceUnit("pcdi-other");
        other.setJtaDataSource("pcdiDeployment");
        other.setExcludeUnlistedClasses(true);
        other.getQualifier().add(PersistenceCDIExtensionTest.UnitA.class.getName());
        other.addClass(PersistenceCDIExtensionTest.Person.class);
        app.persistence().getPersistenceUnit().add(other);
        new ApplicationComposers(App.class).evaluate(app, () -> {
            assertProducedBy(app.beanManager, EntityManager.class, ProducingBean.class);
            assertProducedBy(app.beanManager, EntityManagerFactory.class, ProducingBean.class);
            final Instance<Object> beans = app.beanManager.createInstance();
            final EntityManagerFactory factory = beans.select(EntityManagerFactory.class).get();
            final Metamodel metamodel = beans.select(Metamodel.class).get();
            assertEquals(1, factory.getMetamodel().getEntities().size());
            assertEquals(factory.getMetamodel().getEntities(), metamodel.getEntities());
            assertTrue(beans.select(Metamodel.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE).get().getEntities().isEmpty());

            // the @UnitA EntityManager is still the container-managed one of pcdi-other, the unit with these qualifiers
            final Bean<?> entityManagerBean = app.beanManager.resolve(
                    app.beanManager.getBeans(EntityManager.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE));
            assertTrue(((PassivationCapable) entityManagerBean).getId().startsWith(PersistenceCDIExtension.BEAN_ID_PREFIX));
            inTransaction(() -> {
                final EntityManager entityManager = beans.select(EntityManager.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE).get();
                assertNotNull(entityManager.getMetamodel().entity(PersistenceCDIExtensionTest.Person.class));
                assertNotNull(entityManager.getEntityManagerFactory().getMetamodel().entity(PersistenceCDIExtensionTest.Person.class));
            });
        });
    }

    private void inTransaction(final Runnable task) {
        final TransactionManager transactionManager = SystemInstance.get().getComponent(TransactionManager.class);
        try {
            transactionManager.begin();
            try {
                task.run();
            } finally {
                transactionManager.commit();
            }
        } catch (final RuntimeException | Error e) {
            throw e;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void dependentApplicationFactoryIsDestroyedWithTheUtilityBeans() throws Exception {
        DependentFactoryProducer.CREATED.set(0);
        DependentFactoryProducer.DISPOSED.set(0);
        final App app = new App(PersistenceCDIExtensionTest.UnitA.class.getName(), null, null,
                DependentFactoryProducer.class, UtilityClient.class);
        new ApplicationComposers(App.class).evaluate(app, () -> {
            assertProducedBy(app.beanManager, EntityManagerFactory.class, DependentFactoryProducer.class,
                    PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
            final Instance<Object> beans = app.beanManager.createInstance();
            final Instance<CriteriaBuilder> criteriaBuilders = beans.select(CriteriaBuilder.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
            for (int i = 1; i <= 3; i++) {
                final CriteriaBuilder criteriaBuilder = criteriaBuilders.get();
                assertEquals(i, DependentFactoryProducer.CREATED.get());
                assertEquals(i - 1, DependentFactoryProducer.DISPOSED.get());
                assertNotNull(criteriaBuilder.createTupleQuery());
                criteriaBuilders.destroy(criteriaBuilder);
                assertEquals(i, DependentFactoryProducer.DISPOSED.get());
            }

            // as a dependent object of another bean: the factory lives as long as that bean
            final Instance<UtilityClient> clients = beans.select(UtilityClient.class);
            final UtilityClient client = clients.get();
            assertEquals(5, DependentFactoryProducer.CREATED.get());
            assertEquals(3, DependentFactoryProducer.DISPOSED.get());
            assertNotNull(client.metamodel.getEntities());
            assertNotNull(client.cache);
            clients.destroy(client);
            assertEquals(5, DependentFactoryProducer.DISPOSED.get());
        });
    }

    @Test
    public void singletonApplicationFactoryIsNotDestroyedWithTheUtilityBeans() throws Exception {
        SingletonFactoryProducer.CREATED.set(0);
        SingletonFactoryProducer.DISPOSED.set(0);
        final App app = new App(PersistenceCDIExtensionTest.UnitA.class.getName(), null, null,
                SingletonFactoryProducer.class, UtilityClient.class);
        new ApplicationComposers(App.class).evaluate(app, () -> {
            assertProducedBy(app.beanManager, EntityManagerFactory.class, SingletonFactoryProducer.class,
                    PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
            final Instance<Object> beans = app.beanManager.createInstance();
            final Instance<CriteriaBuilder> criteriaBuilders = beans.select(CriteriaBuilder.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
            for (int i = 1; i <= 3; i++) {
                final CriteriaBuilder criteriaBuilder = criteriaBuilders.get();
                assertNotNull(criteriaBuilder.createTupleQuery());
                criteriaBuilders.destroy(criteriaBuilder);
                assertEquals(1, SingletonFactoryProducer.CREATED.get());
                assertEquals(0, SingletonFactoryProducer.DISPOSED.get());
            }

            final Instance<UtilityClient> clients = beans.select(UtilityClient.class);
            final UtilityClient client = clients.get();
            assertNotNull(client.metamodel.getEntities());
            assertNotNull(client.cache);
            clients.destroy(client);
            assertEquals(1, SingletonFactoryProducer.CREATED.get());
            assertEquals(0, SingletonFactoryProducer.DISPOSED.get());
        });
    }

    @Test
    public void invalidScopeIsADefinitionError() {
        assertDeploymentFails(new App(null, Named.class.getName(), null), "is not a CDI scope annotation");
    }

    @Test
    public void missingScopeIsADefinitionError() {
        assertDeploymentFails(new App(null, "org.example.Missing", null), "cannot be loaded");
    }

    @Test
    public void nonQualifierIsADefinitionError() {
        assertDeploymentFails(new App(NotAQualifier.class.getName(), null, null), "must be annotated with @Qualifier");
    }

    @Test
    public void bindingQualifierUsesItsDefaultValue() throws Exception {
        final App app = new App(BindingMember.class.getName(), null, null, QualifiedClient.class);
        new ApplicationComposers(App.class).evaluate(app, () -> {
            final QualifiedClient client = app.beanManager.createInstance().select(QualifiedClient.class).get();
            assertTrue(client.factory.isOpen());
            assertTrue(client.other.isUnsatisfied());
        });
    }

    @Test
    public void concurrencyStillRequiresNonbindingMembers() {
        assertDeploymentFails(new App(null, null, null, InvalidExecutor.class), "must use @Nonbinding on member value");
    }

    @Test
    public void canBeDeactivated() throws Exception {
        final App app = new App(null, null, "false");
        new ApplicationComposers(App.class).evaluate(app, () -> {
            assertTrue(app.beanManager.getBeans(EntityManager.class).isEmpty());
            assertTrue(app.beanManager.getBeans(EntityManagerFactory.class).isEmpty());
        });
    }

    private void assertProducedBy(final BeanManager beanManager, final Class<?> type, final Class<?> producer,
                                  final Annotation... qualifiers) {
        final Set<Bean<?>> beans = beanManager.getBeans(type, qualifiers);
        assertEquals(1, beans.size());
        assertEquals(producer, beans.iterator().next().getBeanClass());
    }

    private void assertDeploymentFails(final App app, final String message) {
        // OWB reports the definition errors of AfterBeanDiscovery observers through its log only
        final List<String> errors = new CopyOnWriteArrayList<>();
        final Handler handler = new Handler() {
            @Override
            public void publish(final LogRecord record) {
                if (record.getThrown() != null) {
                    errors.add(String.valueOf(record.getThrown().getMessage()));
                }
            }

            @Override
            public void flush() {
                // no-op
            }

            @Override
            public void close() {
                // no-op
            }
        };
        final java.util.logging.Logger owbLogger = java.util.logging.Logger.getLogger("org.apache.webbeans");
        owbLogger.addHandler(handler);
        try {
            new ApplicationComposers(App.class).evaluate(app, () -> {
            });
            fail("deployment should fail");
        } catch (final Exception e) {
            assertTrue(errors + " should contain '" + message + "'", errors.stream().anyMatch(error -> error.contains(message)));
        } finally {
            owbLogger.removeHandler(handler);
        }
    }

    public static class App {
        private final Persistence persistence;
        private final Class<?>[] classes;

        @Inject
        private BeanManager beanManager;

        public App() {
            this(null, null, null);
        }

        public App(final String qualifier, final String scope, final String activation, final Class<?>... classes) {
            this.classes = classes.length == 0 ? new Class<?>[]{Empty.class} : classes;
            final org.apache.openejb.jee.jpa.unit.PersistenceUnit unit = new org.apache.openejb.jee.jpa.unit.PersistenceUnit("pcdi-deployment");
            unit.setJtaDataSource("pcdiDeployment");
            unit.setExcludeUnlistedClasses(true);
            if (qualifier != null) {
                unit.getQualifier().add(qualifier);
            }
            unit.setScope(scope);
            if (activation != null) {
                unit.setProperty(PersistenceCDIExtension.ACTIVATION_PROPERTY, activation);
            }
            persistence = new Persistence(unit);
            persistence.setVersion("3.2");
        }

        @Module
        public Class<?>[] app() {
            return classes;
        }

        @Module
        public Persistence persistence() {
            return persistence;
        }

        @Configuration
        public Properties config() {
            final Properties p = new Properties();
            p.put("pcdiDeployment", "new://Resource?type=DataSource");
            p.put("pcdiDeployment.JdbcDriver", "org.hsqldb.jdbcDriver");
            p.put("pcdiDeployment.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionDeploymentTest");
            return p;
        }
    }

    public static class Empty {
    }

    @ApplicationScoped
    @ManagedExecutorDefinition(name = "java:comp/env/concurrent/InvalidExecutor", qualifiers = BindingMember.class)
    public static class InvalidExecutor {
    }

    public static class QualifiedClient {
        @Inject
        @BindingMember
        private EntityManagerFactory factory;

        @Inject
        @BindingMember("other")
        private Instance<EntityManagerFactory> other;
    }

    public static class ProducingBean {
        @Produces
        @PersistenceContext(unitName = "pcdi-other")
        private EntityManager entityManager;

        @Produces
        @PersistenceUnit(unitName = "pcdi-other")
        private EntityManagerFactory entityManagerFactory;

        @Produces
        @PersistenceCDIExtensionTest.UnitA
        @PersistenceUnit(unitName = "pcdi-deployment")
        private EntityManagerFactory qualifiedFactory;
    }

    /**
     * A factory producer as tutorials write it: a new factory for each injection, closed by a disposer.
     * It hands out the unit's factory and only counts, the unit's factory must stay open.
     */
    public static class DependentFactoryProducer {
        private static final AtomicInteger CREATED = new AtomicInteger();
        private static final AtomicInteger DISPOSED = new AtomicInteger();

        @PersistenceUnit(unitName = "pcdi-deployment")
        private EntityManagerFactory unitFactory;

        @Produces
        @PersistenceCDIExtensionTest.UnitA
        public EntityManagerFactory create() {
            CREATED.incrementAndGet();
            return unitFactory;
        }

        public void close(@Disposes @PersistenceCDIExtensionTest.UnitA final EntityManagerFactory factory) {
            DISPOSED.incrementAndGet();
        }
    }

    public static class SingletonFactoryProducer {
        private static final AtomicInteger CREATED = new AtomicInteger();
        private static final AtomicInteger DISPOSED = new AtomicInteger();

        @PersistenceUnit(unitName = "pcdi-deployment")
        private EntityManagerFactory unitFactory;

        @Produces
        @Singleton
        @PersistenceCDIExtensionTest.UnitA
        public EntityManagerFactory create() {
            CREATED.incrementAndGet();
            return unitFactory;
        }

        public void close(@Disposes @PersistenceCDIExtensionTest.UnitA final EntityManagerFactory factory) {
            DISPOSED.incrementAndGet();
        }
    }

    public static class UtilityClient {
        @Inject
        @PersistenceCDIExtensionTest.UnitA
        private Metamodel metamodel;

        @Inject
        @PersistenceCDIExtensionTest.UnitA
        private Cache cache;
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface NotAQualifier {
    }

    @jakarta.inject.Qualifier
    @Retention(RetentionPolicy.RUNTIME)
    public @interface BindingMember {
        String value() default "";
    }
}
