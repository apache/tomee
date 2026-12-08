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

import jakarta.ejb.EJB;
import jakarta.ejb.Stateless;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManagerFactory;
import org.apache.openejb.AppContext;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.openejb.core.WebContext;
import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.jee.StatelessBean;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.jee.jpa.unit.PersistenceUnit;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.spi.ContainerSystem;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.apache.webbeans.container.BeanManagerImpl;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * In an EAR the beans of a unit outside the web modules are registered once, in the
 * application-level container, and web modules resolve them through it.
 */
@RunWith(ApplicationComposer.class)
public class PersistenceCDIExtensionEarTest {

    @EJB
    private EjbClient ejbClient;

    @Module
    public EjbJar ejb() {
        return new EjbJar().enterpriseBean(new StatelessBean(EjbClient.class));
    }

    @Module
    @Classes(cdi = true, value = WebClient.class)
    public WebApp web() {
        return new WebApp();
    }

    @Module
    public Persistence persistence() {
        final PersistenceUnit unit = new PersistenceUnit("pcdi-ear");
        unit.setJtaDataSource("pcdiEar");
        unit.setExcludeUnlistedClasses(true);
        unit.getQualifier().add(PersistenceCDIExtensionTest.UnitA.class.getName());
        final Persistence persistence = new Persistence(unit);
        persistence.setVersion("3.2");
        return persistence;
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("pcdiEar", "new://Resource?type=DataSource");
        p.put("pcdiEar.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("pcdiEar.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionEarTest");
        return p;
    }

    @Test
    public void ejbModule() {
        assertTrue(ejbClient.isOpen());
    }

    @Test
    public void webModuleResolvesTheApplicationBeans() {
        final WebappWebBeansContext webContext = findWebappContext();
        final BeanManagerImpl webBeanManager = webContext.getBeanManagerImpl();
        final BeanManagerImpl appBeanManager = webContext.getParent().getBeanManagerImpl();

        final Bean<?> appBean = single(appBeanManager, EntityManagerFactory.class);
        assertEquals(appBean, single(webBeanManager, EntityManagerFactory.class));

        final Bean<?> clientBean = webBeanManager.resolve(webBeanManager.getBeans(WebClient.class));
        final CreationalContext<?> creationalContext = webBeanManager.createCreationalContext(clientBean);
        final WebClient client = (WebClient) webBeanManager.getReference(clientBean, WebClient.class, creationalContext);
        assertTrue(client.isOpen());
    }

    private Bean<?> single(final BeanManagerImpl beanManager, final Class<?> type) {
        final java.util.Set<Bean<?>> beans = beanManager.getBeans(type, PersistenceCDIExtensionTest.UnitA.Literal.INSTANCE);
        assertEquals(1, beans.size());
        return beans.iterator().next();
    }

    private WebappWebBeansContext findWebappContext() {
        for (final AppContext appContext : SystemInstance.get().getComponent(ContainerSystem.class).getAppContexts()) {
            for (final WebContext webContext : appContext.getWebContexts()) {
                if (webContext.getWebbeansContext() instanceof WebappWebBeansContext) {
                    return (WebappWebBeansContext) webContext.getWebbeansContext();
                }
            }
        }
        throw new AssertionError("no web module CDI container");
    }

    @Stateless
    public static class EjbClient {
        @Inject
        @PersistenceCDIExtensionTest.UnitA
        private EntityManagerFactory factory;

        public boolean isOpen() {
            return factory.isOpen();
        }
    }

    @ApplicationScoped
    public static class WebClient {
        @Inject
        @PersistenceCDIExtensionTest.UnitA
        private EntityManagerFactory factory;

        public boolean isOpen() {
            assertNotNull(factory);
            return factory.isOpen();
        }
    }
}
