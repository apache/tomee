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

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.persistence.EntityManagerFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.testing.ApplicationComposers;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.apache.openejb.testing.PersistenceRootUrl;
import org.junit.Test;

import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The {@code EntityManagerFactory} bean is named after its unit, but a name that would make the
 * deployment fail (duplicate or {@code x.y}/{@code x} EL name) is not given.
 */
public class PersistenceCDIExtensionBeanNameTest {

    @Test
    public void unitsWithTheSameNameGetNoBeanName() throws Exception {
        final SameUnitName app = new SameUnitName();
        new ApplicationComposers(SameUnitName.class).evaluate(app, () -> {
            final Set<Bean<?>> a = app.beanManager.getBeans(EntityManagerFactory.class, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
            final Set<Bean<?>> b = app.beanManager.getBeans(EntityManagerFactory.class, UnitB.Literal.INSTANCE);
            assertEquals(1, a.size());
            assertEquals(1, b.size());
            assertNull(a.iterator().next().getName());
            assertNull(b.iterator().next().getName());
            assertTrue(app.beanManager.getBeans("pcdi-names").isEmpty());
        });
    }

    @Test
    public void unitNameTakenByAnApplicationBean() throws Exception {
        final NamedClash app = new NamedClash();
        new ApplicationComposers(NamedClash.class).evaluate(app, () -> {
            final Set<Bean<?>> named = app.beanManager.getBeans("pcdi-names");
            assertEquals(1, named.size());
            assertEquals(NamedBean.class, named.iterator().next().getBeanClass());
            assertNull(app.beanManager.getBeans(EntityManagerFactory.class).iterator().next().getName());
        });
    }

    @Test
    public void unitNameClashingWithAPartialName() throws Exception {
        final PartialNameClash app = new PartialNameClash();
        new ApplicationComposers(PartialNameClash.class).evaluate(app, () -> {
            assertEquals(1, app.beanManager.getBeans("pcdi-names.bean").size());
            assertNull(app.beanManager.getBeans(EntityManagerFactory.class).iterator().next().getName());
        });
    }

    @Test
    public void uniqueUnitNameIsTheBeanName() throws Exception {
        final NamedClash app = new NamedClash("pcdi-free");
        new ApplicationComposers(NamedClash.class).evaluate(app, () -> {
            final Set<Bean<?>> named = app.beanManager.getBeans("pcdi-free");
            assertEquals(1, named.size());
            assertTrue(named.iterator().next().getTypes().contains(EntityManagerFactory.class));
        });
    }

    private static PersistenceUnit unit(final String name, final Class<?> qualifier) {
        final PersistenceUnit unit = new PersistenceUnit(name);
        unit.setJtaDataSource("pcdiNames");
        unit.setExcludeUnlistedClasses(true);
        if (qualifier != null) {
            unit.getQualifier().add(qualifier.getName());
        }
        return unit;
    }

    private static Persistence persistence(final PersistenceUnit unit) {
        final Persistence persistence = new Persistence(unit);
        persistence.setVersion("3.2");
        return persistence;
    }

    public abstract static class Base {
        @Inject
        protected BeanManager beanManager;

        @Configuration
        public Properties config() {
            final Properties p = new Properties();
            p.put("pcdiNames", "new://Resource?type=DataSource");
            p.put("pcdiNames.JdbcDriver", "org.hsqldb.jdbcDriver");
            p.put("pcdiNames.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionBeanNameTest");
            return p;
        }
    }

    /**
     * Two modules (two persistence.xml roots) each declaring a unit named {@code pcdi-names}.
     */
    public static class SameUnitName extends Base {
        @Module
        @Classes(cdi = true, value = Empty.class)
        public org.apache.openejb.jee.EjbJar ejb() {
            return new org.apache.openejb.jee.EjbJar();
        }

        @Module
        @PersistenceRootUrl("file:/pcdi/a.jar")
        public Persistence a() {
            return persistence(unit("pcdi-names", PersistenceCDIExtensionTest.UnitA.class));
        }

        @Module
        @PersistenceRootUrl("file:/pcdi/b.jar")
        public Persistence b() {
            return persistence(unit("pcdi-names", UnitB.class));
        }
    }

    public static class NamedClash extends Base {
        private final String unitName;

        public NamedClash() {
            this("pcdi-names");
        }

        public NamedClash(final String unitName) {
            this.unitName = unitName;
        }

        @Module
        @Classes(cdi = true, value = NamedBean.class)
        public org.apache.openejb.jee.EjbJar ejb() {
            return new org.apache.openejb.jee.EjbJar();
        }

        @Module
        public Persistence persistence() {
            return PersistenceCDIExtensionBeanNameTest.persistence(unit(unitName, null));
        }
    }

    public static class PartialNameClash extends Base {
        @Module
        @Classes(cdi = true, value = DottedNamedBean.class)
        public org.apache.openejb.jee.EjbJar ejb() {
            return new org.apache.openejb.jee.EjbJar();
        }

        @Module
        public Persistence persistence() {
            return PersistenceCDIExtensionBeanNameTest.persistence(unit("pcdi-names", null));
        }
    }

    public static class Empty {
    }

    @jakarta.inject.Qualifier
    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
    public @interface UnitB {
        final class Literal extends jakarta.enterprise.util.AnnotationLiteral<UnitB> implements UnitB {
            public static final Literal INSTANCE = new Literal();
        }
    }

    @Named("pcdi-names")
    @ApplicationScoped
    public static class NamedBean {
    }

    @Named("pcdi-names.bean")
    @ApplicationScoped
    public static class DottedNamedBean {
    }
}
