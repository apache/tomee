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
package org.apache.openejb.assembler.classic;

import jakarta.persistence.EntityManagerFactory;
import org.apache.openejb.persistence.PersistenceUnitInfoImpl;
import org.apache.openejb.util.reflection.Reflections;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

/**
 * An application may close a container-managed {@code EntityManagerFactory} itself. Undeploy
 * ({@code closeIfOpen()}) must then not call {@code close()} on it a second time, which the providers reject with
 * "Attempting to execute an operation on a closed EntityManagerFactory" and which made
 * {@code Assembler.destroyApplication} report an undeploy error.
 *
 * @see <a href="https://issues.apache.org/jira/browse/TOMEE-4650">TOMEE-4650</a>
 */
public class ReloadableEntityManagerFactoryCloseTest {

    @Test
    public void undeployDoesNotCloseAnAlreadyClosedDelegate() {
        final AtomicInteger closeCalls = new AtomicInteger();
        final ReloadableEntityManagerFactory remf = newReloadableEntityManagerFactory();
        Reflections.set(remf, "delegate", closeCountingEntityManagerFactory(closeCalls));

        // the application closes the EMF itself
        remf.close();
        assertEquals(1, closeCalls.get());

        // undeploy must then not close it a second time
        remf.closeIfOpen();
        assertEquals("undeploy must not close an already closed EntityManagerFactory", 1, closeCalls.get());
    }

    @Test
    public void undeployClosesAnOpenDelegate() {
        final AtomicInteger closeCalls = new AtomicInteger();
        final ReloadableEntityManagerFactory remf = newReloadableEntityManagerFactory();
        Reflections.set(remf, "delegate", closeCountingEntityManagerFactory(closeCalls));

        remf.closeIfOpen();
        assertEquals(1, closeCalls.get());
    }

    @Test
    public void undeployDoesNotCreateTheDelegateOfAnUnusedLazyUnit() {
        final ReloadableEntityManagerFactory remf = newReloadableEntityManagerFactory();

        remf.closeIfOpen();
        assertNull("closing an unused lazy unit must not create its EntityManagerFactory",
                Reflections.get(remf, "delegate"));
    }

    @Test
    public void applicationClosingTwiceGetsIllegalStateException() {
        final AtomicInteger closeCalls = new AtomicInteger();
        final ReloadableEntityManagerFactory remf = newReloadableEntityManagerFactory();
        Reflections.set(remf, "delegate", closeCountingEntityManagerFactory(closeCalls));

        remf.close();
        try {
            remf.close();
            fail("EntityManagerFactory.close() on a closed factory must throw IllegalStateException");
        } catch (final IllegalStateException expected) {
            // spec behaviour, the application call is not swallowed
        }
    }

    private ReloadableEntityManagerFactory newReloadableEntityManagerFactory() {
        final PersistenceUnitInfoImpl unitInfo = new PersistenceUnitInfoImpl();
        unitInfo.setPersistenceUnitName("close-test-unit");
        unitInfo.setProperties(new Properties());
        // keep the constructor from eagerly building the real EMF
        unitInfo.setLazilyInitialized(true);

        final EntityManagerFactoryCallable callable = new EntityManagerFactoryCallable(
                "org.apache.openjpa.persistence.PersistenceProviderImpl", unitInfo,
                getClass().getClassLoader(), null, false);

        return new ReloadableEntityManagerFactory(getClass().getClassLoader(), callable, unitInfo);
    }

    /**
     * A minimal {@code EntityManagerFactory} counting {@code close()} calls, reporting itself
     * as closed afterwards and rejecting a second {@code close()}, as the providers do.
     */
    private EntityManagerFactory closeCountingEntityManagerFactory(final AtomicInteger closeCalls) {
        final boolean[] open = {true};

        final InvocationHandler handler = (final Object proxy, final Method method, final Object[] args) -> {
            switch (method.getName()) {
                case "close":
                    if (!open[0]) {
                        throw new IllegalStateException("closed");
                    }
                    closeCalls.incrementAndGet();
                    open[0] = false;
                    return null;
                case "isOpen":
                    return open[0];
                default:
                    return null;
            }
        };

        return EntityManagerFactory.class.cast(Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{EntityManagerFactory.class},
                handler));
    }
}
