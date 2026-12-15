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

import org.apache.openejb.OpenEJB;
import org.apache.openejb.assembler.classic.Assembler;
import org.apache.openejb.assembler.classic.SecurityServiceInfo;
import org.apache.openejb.assembler.classic.TransactionServiceInfo;
import org.apache.openejb.config.ConfigurationFactory;
import org.apache.openejb.core.LocalInitialContextFactory;
import org.apache.openejb.core.ivm.BaseEjbProxyHandler;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.ManagedBean;
import org.apache.openejb.util.proxy.LocalBeanProxyFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import jakarta.ejb.NoSuchEJBException;
import javax.naming.InitialContext;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A remove through a managed bean proxy must not fail when a concurrent call invalidated the
 * reference meanwhile, e.g. a call that waited for the instance the remove discarded.
 *
 * @see <a href="https://issues.apache.org/jira/browse/TOMEE-4740">TOMEE-4740</a>
 */
public class ManagedObjectHandlerRemoveTest {

    @Before
    public void setUp() throws Exception {
        System.setProperty(javax.naming.Context.INITIAL_CONTEXT_FACTORY, LocalInitialContextFactory.class.getName());

        final ConfigurationFactory config = new ConfigurationFactory();
        final Assembler assembler = new Assembler();

        assembler.createTransactionManager(config.configureService(TransactionServiceInfo.class));
        assembler.createSecurityService(config.configureService(SecurityServiceInfo.class));

        final EjbJar ejbJar = new EjbJar();
        ejbJar.addEnterpriseBean(new ManagedBean("Widget", Widget.class.getName(), true)).localBean();
        assembler.createApplication(config.configureApplication(ejbJar));
    }

    @After
    public void tearDown() throws Exception {
        Widget.invalidatedDuringRemove = null;
        OpenEJB.destroy();
    }

    @Test
    public void removeSucceedsWhenTheReferenceIsInvalidatedWhileRemoving() throws Exception {
        final Widget widget = (Widget) new InitialContext().lookup("WidgetLocalBean");
        assertTrue(widget.ping());

        // what a call waiting for the removed instance does to all handlers of the bean identity
        Widget.invalidatedDuringRemove = (BaseEjbProxyHandler) LocalBeanProxyFactory.getInvocationHandler(widget);
        // a no-arg remove() of the proxy is handled by ManagedObjectHandler.remove
        widget.remove();

        assertFalse(Widget.invalidatedDuringRemove.isValid());
        try {
            widget.ping();
            fail("the reference of a removed instance must be invalid");
        } catch (final NoSuchEJBException expected) {
            // removed
        }
    }

    public static class Widget {
        private static volatile BaseEjbProxyHandler invalidatedDuringRemove;

        public boolean ping() {
            return true;
        }

        public void remove() {
            final BaseEjbProxyHandler handler = invalidatedDuringRemove;
            if (handler != null) {
                handler.invalidateReference();
            }
        }
    }
}
