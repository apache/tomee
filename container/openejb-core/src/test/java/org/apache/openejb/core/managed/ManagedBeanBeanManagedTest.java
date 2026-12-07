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
package org.apache.openejb.core.managed;

import org.apache.openejb.AppContext;
import org.apache.openejb.BeanContext;
import org.apache.openejb.OpenEJB;
import org.apache.openejb.assembler.classic.Assembler;
import org.apache.openejb.assembler.classic.SecurityServiceInfo;
import org.apache.openejb.assembler.classic.TransactionServiceInfo;
import org.apache.openejb.config.ConfigurationFactory;
import org.apache.openejb.core.LocalInitialContextFactory;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.ManagedBean;
import org.apache.openejb.jee.TransactionType;
import org.apache.openejb.loader.SystemInstance;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import jakarta.annotation.Resource;
import jakarta.ejb.EJBException;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.SystemException;
import jakarta.transaction.Transaction;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.UserTransaction;
import javax.naming.InitialContext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A bean-managed transaction a managed bean leaves open at the end of a business method stays
 * associated with the instance, like for a stateful bean, instead of the instance being lost.
 * This is how the TomEE Arquillian adapter deploys test classes, which the Jakarta Transactions
 * TCK Faces vehicle then uses as a CDI bean.
 *
 * @see <a href="https://issues.apache.org/jira/browse/TOMEE-4740">TOMEE-4740</a>
 */
public class ManagedBeanBeanManagedTest {

    private Assembler assembler;
    private AppContext appContext;
    private TransactionManager transactionManager;

    @Before
    public void setUp() throws Exception {
        System.setProperty(javax.naming.Context.INITIAL_CONTEXT_FACTORY, LocalInitialContextFactory.class.getName());

        final ConfigurationFactory config = new ConfigurationFactory();
        assembler = new Assembler();

        assembler.createTransactionManager(config.configureService(TransactionServiceInfo.class));
        assembler.createSecurityService(config.configureService(SecurityServiceInfo.class));

        final EjbJar ejbJar = new EjbJar();
        // the same descriptor org.apache.openejb.arquillian.common.TestClassDiscoverer creates
        final ManagedBean bean = ejbJar.addEnterpriseBean(new ManagedBean("MyBean", MyBean.class.getName(), true));
        bean.localBean();
        bean.setTransactionType(TransactionType.BEAN);

        appContext = assembler.createApplication(config.configureApplication(ejbJar));
        transactionManager = SystemInstance.get().getComponent(TransactionManager.class);
    }

    @After
    public void tearDown() throws Exception {
        OpenEJB.destroy();
    }

    @Test
    public void transactionLeftOpenIsResumedByTheNextCall() throws Exception {
        final MyBean bean = lookup();

        bean.begin();
        assertEquals(Status.STATUS_ACTIVE, bean.status());

        bean.rollbackOnly();
        assertEquals(Status.STATUS_MARKED_ROLLBACK, bean.status());

        bean.rollback();
        assertEquals(Status.STATUS_NO_TRANSACTION, bean.status());

        // the instance is usable again once its transaction completed
        bean.begin();
        assertEquals(Status.STATUS_ACTIVE, bean.status());
        bean.commit();
        assertEquals(Status.STATUS_NO_TRANSACTION, bean.status());
    }

    @Test
    public void transactionLeftOpenIsNotAssociatedWithTheCaller() throws Exception {
        final MyBean bean = lookup();

        bean.begin();
        assertNull(transactionManager.getTransaction());

        bean.commit();
        assertNull(transactionManager.getTransaction());
    }

    @Test
    public void transactionBegunAfterCommittingTheResumedOneIsKept() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization first = new RecordingSynchronization();
        final RecordingSynchronization second = new RecordingSynchronization();

        bean.beginAndKeep(first);
        // the commit completes the transaction the instance is registered with while the call still runs
        final Transaction kept = bean.commitAndBegin(second);
        assertEquals(Status.STATUS_COMMITTED, first.completionStatus());
        assertEquals(RecordingSynchronization.NOT_COMPLETED, second.completionStatus());

        assertSame(kept, bean.currentTransaction());
        bean.commit();
        assertEquals(Status.STATUS_COMMITTED, second.completionStatus());
    }

    @Test
    public void instanceStaysInUseAfterCommittingTheResumedTransaction() throws Exception {
        final MyBean bean = lookup();

        bean.begin();
        final Throwable rejection = bean.commitAndCallConcurrently(bean);
        assertTrue("a concurrent call must be rejected while the call still runs, got " + rejection,
            hasCauseWithMessage(rejection, "Concurrent calls not allowed"));
        assertEquals(Status.STATUS_NO_TRANSACTION, bean.status());
    }

    @Test
    public void rejectedConcurrentRemoveKeepsTheTransactionOfTheRunningCall() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Transaction> kept = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        final Thread running = new Thread(() -> {
            try {
                kept.set(bean.beginAndAwait(synchronization, entered, release));
            } catch (final Throwable e) {
                failure.set(e);
            }
        });
        running.start();
        assertTrue(entered.await(30, TimeUnit.SECONDS));

        try {
            ((BeanContext.Removable) bean).$$remove();
        } catch (final Exception rejected) {
            // the instance is in use by the running call
        }
        release.countDown();
        running.join();

        assertNull(failure.get());
        assertEquals(RecordingSynchronization.NOT_COMPLETED, synchronization.completionStatus());
        assertSame(kept.get(), bean.currentTransaction());
        bean.commit();
        assertEquals(Status.STATUS_COMMITTED, synchronization.completionStatus());
    }

    @Test
    public void transactionLeftOpenIsRolledBackWhenTheInstanceIsRemoved() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();

        bean.beginAndKeep(synchronization);
        // how the CDI container destroys the bean
        ((BeanContext.Removable) bean).$$remove();

        assertEquals(Status.STATUS_ROLLEDBACK, synchronization.completionStatus());
        assertNull(transactionManager.getTransaction());
    }

    @Test
    public void removingTheInstanceInTheCallersTransactionOnlyRollsBackTheBeanTransaction() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();

        transactionManager.begin();
        try {
            final Transaction callerTransaction = transactionManager.getTransaction();

            bean.beginAndKeep(synchronization);
            ((BeanContext.Removable) bean).$$remove();

            assertEquals(Status.STATUS_ROLLEDBACK, synchronization.completionStatus());
            assertSame(callerTransaction, transactionManager.getTransaction());
            assertEquals(Status.STATUS_ACTIVE, callerTransaction.getStatus());
        } finally {
            transactionManager.rollback();
        }
    }

    @Test
    public void transactionLeftOpenIsRolledBackWhenTheInstanceIsDiscarded() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();

        try {
            bean.beginAndFail(synchronization);
            fail("the system exception must reach the caller");
        } catch (final EJBException expected) {
            // the container discards the instance
        }

        assertEquals(Status.STATUS_ROLLEDBACK, synchronization.completionStatus());
        assertNull(transactionManager.getTransaction());
    }

    @Test
    public void resumedTransactionIsRolledBackWhenTheInstanceIsDiscarded() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();

        bean.beginAndKeep(synchronization);
        try {
            bean.fail();
            fail("the system exception must reach the caller");
        } catch (final EJBException expected) {
            // the container discards the instance
        }

        assertEquals(Status.STATUS_ROLLEDBACK, synchronization.completionStatus());
        assertNull(transactionManager.getTransaction());
    }

    @Test
    public void transactionLeftOpenIsRolledBackOnUndeploy() throws Exception {
        final MyBean bean = lookup();
        final RecordingSynchronization synchronization = new RecordingSynchronization();

        bean.beginAndKeep(synchronization);
        assembler.destroyApplication(appContext);

        assertEquals(Status.STATUS_ROLLEDBACK, synchronization.completionStatus());
    }

    private MyBean lookup() throws Exception {
        return (MyBean) new InitialContext().lookup("MyBeanLocalBean");
    }

    private boolean hasCauseWithMessage(final Throwable throwable, final String message) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(message)) {
                return true;
            }
        }
        return false;
    }

    public static class RecordingSynchronization implements Synchronization {
        public static final int NOT_COMPLETED = -1;

        private volatile int completionStatus = NOT_COMPLETED;

        @Override
        public void beforeCompletion() {
            // no-op
        }

        @Override
        public void afterCompletion(final int status) {
            completionStatus = status;
        }

        public int completionStatus() {
            return completionStatus;
        }
    }

    public static class MyBean {
        @Resource
        private UserTransaction transaction;

        @Resource
        private TransactionManager transactionManager;

        public Transaction beginAndKeep(final Synchronization synchronization) throws Exception {
            transaction.begin();
            final Transaction current = transactionManager.getTransaction();
            current.registerSynchronization(synchronization);
            return current;
        }

        public void beginAndFail(final Synchronization synchronization) throws Exception {
            beginAndKeep(synchronization);
            throw new IllegalStateException("discard this instance");
        }

        public Transaction beginAndAwait(final Synchronization synchronization, final CountDownLatch entered,
                                         final CountDownLatch release) throws Exception {
            final Transaction current = beginAndKeep(synchronization);
            entered.countDown();
            if (!release.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("never released");
            }
            return current;
        }

        public Transaction commitAndBegin(final Synchronization synchronization) throws Exception {
            transaction.commit();
            return beginAndKeep(synchronization);
        }

        /**
         * @return why the concurrent call on the same instance failed, or null when it did not fail
         */
        public Throwable commitAndCallConcurrently(final MyBean self) throws Exception {
            transaction.commit();

            final AtomicReference<Throwable> rejection = new AtomicReference<>();
            final Thread concurrentCall = new Thread(() -> {
                try {
                    self.status();
                } catch (final Throwable e) {
                    rejection.set(e);
                }
            });
            concurrentCall.start();
            concurrentCall.join();
            return rejection.get();
        }

        public void fail() {
            throw new IllegalStateException("discard this instance");
        }

        public Transaction currentTransaction() throws SystemException {
            return transactionManager.getTransaction();
        }

        public void begin() throws Exception {
            transaction.begin();
        }

        public int status() throws SystemException {
            return transaction.getStatus();
        }

        public void rollbackOnly() throws SystemException {
            transaction.setRollbackOnly();
        }

        public void commit() throws Exception {
            transaction.commit();
        }

        public void rollback() throws SystemException {
            transaction.rollback();
        }
    }
}
