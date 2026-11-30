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
package org.apache.openejb.core.ivm.naming;

import org.apache.openejb.AppContext;
import org.apache.openejb.BeanContext;
import org.apache.openejb.assembler.classic.Assembler;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.SingletonBean;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.spi.ContainerSystem;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import jakarta.ejb.Singleton;
import javax.naming.Context;
import javax.naming.NameNotFoundException;
import javax.naming.OperationNotSupportedException;
import java.util.Properties;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

/**
 * The beans of the web module of an ear are deployed by the web app builder after createApplication
 * has returned. Their component naming context has to be read only too, and the application context
 * must only be closed once that last module is in.
 */
@RunWith(ApplicationComposer.class)
public class EarWebModuleReadOnlyTest {

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.setProperty(Assembler.FORCE_READ_ONLY_APP_NAMING, "true");
        return p;
    }

    @Module
    public EjbJar ejbs() {
        return new EjbJar("ejbs").enterpriseBean(new SingletonBean(EjbModuleBean.class));
    }

    @Module
    @Classes(value = WarBean.class, cdi = true)
    public WebApp war() {
        return new WebApp();
    }

    @Test
    public void webModuleBeanAndAppContextAreReadOnly() throws Exception {
        final ContainerSystem containerSystem = SystemInstance.get().getComponent(ContainerSystem.class);
        BeanContext warBean = null;
        for (final BeanContext beanContext : containerSystem.deployments()) {
            if (WarBean.class == beanContext.getBeanClass()) {
                warBean = beanContext;
            }
        }
        assertNotNull("the war bean must be deployed", warBean);
        assertReadOnly(warBean.getJndiContext());

        final AppContext appContext = warBean.getModuleContext().getAppContext();
        assertReadOnly(appContext.getAppJndiContext());
    }

    private static void assertReadOnly(final Context ctx) throws Exception {
        try {
            ctx.bind("newName", "newValue");
        } catch (final OperationNotSupportedException expected) {
            return;
        }
        try {
            assertNull(ctx.lookup("newName"));
        } catch (final NameNotFoundException expected) {
            return;
        }
        fail("the write went through");
    }

    public static class EjbModuleBean {
    }

    @Singleton
    public static class WarBean {
    }
}
