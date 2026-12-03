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
package org.apache.openejb.resource.jdbc;

import org.apache.openejb.jee.SingletonBean;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import jakarta.annotation.Resource;
import jakarta.ejb.EJB;
import jakarta.ejb.EJBContext;
import jakarta.ejb.EJBException;
import jakarta.ejb.LocalBean;
import jakarta.ejb.Singleton;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/**
 * A JTA managed datasource must give every pooled connection back once the transaction completes.
 * The pool holds a single connection, so a leaked one makes the next borrow time out.
 */
@RunWith(ApplicationComposer.class)
public class ManagedConnectionLeakTest {
    @EJB
    private Persister persister;

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("openejb.jdbc.datasource-creator", "dbcp-alternative");

        p.put("managed", "new://Resource?type=DataSource");
        p.put("managed.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("managed.JdbcUrl", "jdbc:hsqldb:mem:leak");
        p.put("managed.UserName", "sa");
        p.put("managed.Password", "");
        p.put("managed.JtaManaged", "true");
        p.put("managed.MaxTotal", "1");
        p.put("managed.MaxIdle", "1");
        p.put("managed.MaxWaitMillis", "500");
        return p;
    }

    @Module
    public SingletonBean app() throws Exception {
        return (SingletonBean) new SingletonBean(Persister.class).localBean();
    }

    @Test
    public void isClosedAfterCompletionDoesNotBorrowAConnection() throws SQLException {
        // given: a JPA provider closes its unused connection when the transaction completes
        persister.checkIsClosedAfterCompletion();

        // when
        persister.query();

        // then: the pool still had its connection, query() did not time out
    }

    @Test
    public void connectionUsedInRollbackOnlyTransactionIsReleased() throws SQLException {
        // given
        try {
            persister.queryInRollbackOnlyTransaction();
        } catch (final EJBException ignored) {
            // without the fix the synchronization registration fails, the connection must still go back
        }

        // when
        persister.query();

        // then: the pool still had its connection, query() did not time out
    }

    @LocalBean
    @Singleton
    public static class Persister {
        @Resource(name = "managed")
        private DataSource ds;

        @Resource
        private EJBContext context;

        @Resource
        private TransactionSynchronizationRegistry registry;

        public void checkIsClosedAfterCompletion() throws SQLException {
            final Connection connection = ds.getConnection();
            registry.registerInterposedSynchronization(new Synchronization() {
                @Override
                public void beforeCompletion() {
                    // no-op
                }

                @Override
                public void afterCompletion(final int status) {
                    try {
                        if (!connection.isClosed()) {
                            connection.close();
                        }
                    } catch (final SQLException e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
        }

        public void queryInRollbackOnlyTransaction() throws SQLException {
            context.setRollbackOnly();
            query();
        }

        public void query() throws SQLException {
            try (Connection connection = ds.getConnection(); Statement statement = connection.createStatement()) {
                statement.execute("SELECT 1 FROM INFORMATION_SCHEMA.SYSTEM_USERS");
            }
        }
    }
}
