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
package org.apache.openejb.persistence;

import org.apache.openejb.jee.Empty;
import org.apache.openejb.jee.StatelessBean;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import jakarta.ejb.EJB;
import jakarta.ejb.LocalBean;
import jakarta.ejb.Stateless;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceUnit;
import jakarta.persistence.Query;
import java.util.Properties;

import static org.junit.Assert.assertEquals;

/**
 * {@code EntityManagerFactory.addNamedQuery} with a query of a container-managed {@code EntityManager}: TomEE wraps
 * that query ({@link JtaQuery}), and the provider rejected the wrapper with a {@code ClassCastException}.
 */
@RunWith(ApplicationComposer.class)
public class JtaQueryAddNamedQueryTest {
    @EJB
    private NamedQueries namedQueries;

    @Test
    public void insideTransaction() {
        assertEquals("3 COMMIT", namedQueries.addAndReadInTransaction("inTx", 3));
    }

    @Test
    public void withoutTransaction() {
        assertEquals("5 COMMIT", namedQueries.addAndReadWithoutTransaction("noTx", 5));
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("JtaQueryAddNamedQueryTest", "new://Resource?type=DataSource");
        p.put("JtaQueryAddNamedQueryTest.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("JtaQueryAddNamedQueryTest.JdbcUrl", "jdbc:hsqldb:mem:JtaQueryAddNamedQueryTest");
        return p;
    }

    @Module
    public StatelessBean app() {
        final StatelessBean bean = new StatelessBean(NamedQueries.class);
        bean.setLocalBean(new Empty());
        return bean;
    }

    @Module
    public Persistence persistence() {
        final org.apache.openejb.jee.jpa.unit.PersistenceUnit unit =
                new org.apache.openejb.jee.jpa.unit.PersistenceUnit("named-query-unit");
        unit.addClass(Item.class);
        unit.setProperty("openjpa.jdbc.SynchronizeMappings", "buildSchema(ForeignKeys=true)");
        unit.setProperty("openjpa.RuntimeUnenhancedClasses", "supported");
        unit.setExcludeUnlistedClasses(true);
        return new Persistence(unit);
    }

    @LocalBean
    @Stateless
    public static class NamedQueries {
        @PersistenceContext
        private EntityManager em;

        @PersistenceUnit
        private EntityManagerFactory emf;

        public String addAndReadInTransaction(final String name, final int maxResults) {
            return addAndRead(name, maxResults);
        }

        @TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
        public String addAndReadWithoutTransaction(final String name, final int maxResults) {
            return addAndRead(name, maxResults);
        }

        private String addAndRead(final String name, final int maxResults) {
            final Query query = em.createQuery("SELECT i FROM JtaQueryAddNamedQueryTest$Item i");
            query.setMaxResults(maxResults);
            query.setFlushMode(FlushModeType.COMMIT);
            emf.addNamedQuery(name, query);

            final Query named = em.createNamedQuery(name);
            return named.getMaxResults() + " " + named.getFlushMode();
        }
    }

    @Entity
    public static class Item {
        @Id
        private long id;
    }
}
