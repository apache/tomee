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
package org.apache.openejb.core.stateful;

import org.apache.openejb.OpenEJB;
import org.apache.openejb.assembler.classic.Assembler;
import org.apache.openejb.assembler.classic.SecurityServiceInfo;
import org.apache.openejb.assembler.classic.StatefulSessionContainerInfo;
import org.apache.openejb.assembler.classic.TransactionServiceInfo;
import org.apache.openejb.config.ConfigurationFactory;
import org.apache.openejb.core.LocalInitialContextFactory;
import org.apache.openejb.core.ivm.BaseEjbProxyHandler;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.StatefulBean;
import org.apache.openejb.util.proxy.ProxyManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import jakarta.annotation.PreDestroy;
import jakarta.ejb.CreateException;
import jakarta.ejb.EJBHome;
import jakarta.ejb.EJBLocalHome;
import jakarta.ejb.EJBLocalObject;
import jakarta.ejb.EJBObject;
import jakarta.ejb.Handle;
import jakarta.ejb.Init;
import jakarta.ejb.LocalHome;
import jakarta.ejb.NoSuchObjectLocalException;
import jakarta.ejb.Remove;
import jakarta.ejb.RemoteHome;
import javax.naming.InitialContext;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A remove through the component interface or the home with a handle must not fail when a concurrent call invalidated the
 * reference meanwhile, e.g. a call that waited for the instance the remove discarded.
 *
 * @see <a href="https://issues.apache.org/jira/browse/TOMEE-4740">TOMEE-4740</a>
 */
public class StatefulEjbObjectHandlerRemoveTest {

    @Before
    public void setUp() throws Exception {
        System.setProperty(javax.naming.Context.INITIAL_CONTEXT_FACTORY, LocalInitialContextFactory.class.getName());

        final ConfigurationFactory config = new ConfigurationFactory();
        final Assembler assembler = new Assembler();

        assembler.createTransactionManager(config.configureService(TransactionServiceInfo.class));
        assembler.createSecurityService(config.configureService(SecurityServiceInfo.class));
        assembler.createContainer(config.configureService(StatefulSessionContainerInfo.class));

        final EjbJar ejbJar = new EjbJar();
        ejbJar.addEnterpriseBean(new StatefulBean("Widget", Widget.class));
        assembler.createApplication(config.configureApplication(ejbJar));
    }

    @After
    public void tearDown() throws Exception {
        Widget.invalidatedDuringRemove = null;
        OpenEJB.destroy();
    }

    @Test
    public void removeSucceedsWhenTheReferenceIsInvalidatedWhileRemoving() throws Exception {
        final WidgetLocalHome home = (WidgetLocalHome) new InitialContext().lookup("WidgetLocalHome");
        final WidgetLocalObject widget = home.create();
        assertTrue(widget.ping());

        // what a call waiting for the removed instance does to all handlers of the bean identity
        Widget.invalidatedDuringRemove = (BaseEjbProxyHandler) ProxyManager.getInvocationHandler(widget);
        widget.remove();

        assertFalse(Widget.invalidatedDuringRemove.isValid());
        try {
            widget.ping();
            fail("the reference of a removed instance must be invalid");
        } catch (final NoSuchObjectLocalException expected) {
            // removed
        }
    }

    @Test
    public void removeWithHandleSucceedsWhenTheReferenceIsInvalidatedWhileRemoving() throws Exception {
        final WidgetRemoteHome home = (WidgetRemoteHome) new InitialContext().lookup("WidgetRemoteHome");
        final WidgetRemoteObject widget = home.create();
        assertTrue(widget.ping());
        final Handle handle = widget.getHandle();

        // what a call waiting for the removed instance does to all handlers of the bean identity
        Widget.invalidatedDuringRemove = (BaseEjbProxyHandler) ProxyManager.getInvocationHandler(handle.getEJBObject());
        home.remove(handle);

        assertFalse(Widget.invalidatedDuringRemove.isValid());
        try {
            widget.ping();
            fail("the reference of a removed instance must be invalid");
        } catch (final NoSuchObjectException expected) {
            // removed
        }
    }

    @LocalHome(WidgetLocalHome.class)
    @RemoteHome(WidgetRemoteHome.class)
    public static class Widget {
        private static volatile BaseEjbProxyHandler invalidatedDuringRemove;

        @Init
        public void create() {
            // no-op
        }

        @Remove
        public void remove() {
            // no-op
        }

        public boolean ping() {
            return true;
        }

        @PreDestroy
        public void destroy() {
            final BaseEjbProxyHandler handler = invalidatedDuringRemove;
            if (handler != null) {
                handler.invalidateReference();
            }
        }
    }

    public interface WidgetLocalHome extends EJBLocalHome {
        WidgetLocalObject create() throws CreateException;
    }

    public interface WidgetLocalObject extends EJBLocalObject {
        boolean ping();
    }

    public interface WidgetRemoteHome extends EJBHome {
        WidgetRemoteObject create() throws CreateException, RemoteException;
    }

    public interface WidgetRemoteObject extends EJBObject {
        boolean ping() throws RemoteException;
    }
}
