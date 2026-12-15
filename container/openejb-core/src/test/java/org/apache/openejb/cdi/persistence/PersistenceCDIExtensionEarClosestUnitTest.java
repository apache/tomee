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
import jakarta.enterprise.inject.spi.PassivationCapable;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Metamodel;
import org.apache.openejb.AppContext;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.openejb.config.DeploymentLoader;
import org.apache.openejb.config.WebModule;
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
import org.apache.openejb.testing.PersistenceRootUrl;
import org.apache.webbeans.container.BeanManagerImpl;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * In an EAR whose application level and web module both have an unqualified unit of the same name,
 * the web module's CDI container gets the beans of its own unit, the closest one, and not the
 * inherited beans of the application-level unit.
 */
@RunWith(ApplicationComposer.class)
public class PersistenceCDIExtensionEarClosestUnitTest {

    private static final String UNIT = "pcdi-closest";
    private static final String WEB_ROOT_URL = "file:/pcdi-closest-web/";

    @EJB
    private EjbClient ejbClient;

    @Module
    public EjbJar ejb() {
        return new EjbJar().enterpriseBean(new StatelessBean(EjbClient.class));
    }

    @Module
    @Classes(cdi = true, value = WebClient.class)
    public WebModule web() throws MalformedURLException {
        final WebModule webModule = new WebModule(new WebApp().contextRoot("closest"), "/closest",
                Thread.currentThread().getContextClassLoader(), "", "closest");
        // what DeploymentLoader records for the persistence.xml files of a web module of an EAR
        webModule.getAltDDs().put(DeploymentLoader.EAR_WEBAPP_PERSISTENCE_XML_JARS, List.of(new URL(WEB_ROOT_URL)));
        return webModule;
    }

    @Module
    @PersistenceRootUrl("file:/pcdi-closest-app/")
    public Persistence applicationUnit() {
        return persistence(unit());
    }

    @Module
    @PersistenceRootUrl(WEB_ROOT_URL)
    public Persistence webUnit() {
        final PersistenceUnit unit = unit();
        unit.addClass(PersistenceCDIExtensionTest.Person.class);
        return persistence(unit);
    }

    @Configuration
    public Properties config() {
        final Properties p = new Properties();
        p.put("pcdiClosest", "new://Resource?type=DataSource");
        p.put("pcdiClosest.JdbcDriver", "org.hsqldb.jdbcDriver");
        p.put("pcdiClosest.JdbcUrl", "jdbc:hsqldb:mem:PersistenceCDIExtensionEarClosestUnitTest");
        return p;
    }

    @Test
    public void applicationContainerUsesTheApplicationUnit() {
        assertFalse(ejbClient.managesPerson());
    }

    @Test
    public void webModuleUsesItsOwnUnit() {
        final WebappWebBeansContext webContext = findWebappContext();
        final BeanManagerImpl webBeanManager = webContext.getBeanManagerImpl();
        final BeanManagerImpl appBeanManager = webContext.getParent().getBeanManagerImpl();

        for (final Class<?> type : new Class<?>[]{EntityManagerFactory.class, Metamodel.class}) {
            final String appId = unitBeanId(appBeanManager, type);
            final String webId = unitBeanId(webBeanManager, type);
            assertNotEquals(type.getName(), appId, webId);
        }

        final Bean<?> clientBean = webBeanManager.resolve(webBeanManager.getBeans(WebClient.class));
        final CreationalContext<?> creationalContext = webBeanManager.createCreationalContext(clientBean);
        final WebClient client = (WebClient) webBeanManager.getReference(clientBean, WebClient.class, creationalContext);
        assertTrue(client.factoryManagesPerson());
        assertTrue(client.metamodelManagesPerson());
    }

    private String unitBeanId(final BeanManagerImpl beanManager, final Class<?> type) {
        final Set<Bean<?>> beans = beanManager.getBeans(type);
        assertEquals(type.getName(), 1, beans.size());
        final String id = ((PassivationCapable) beans.iterator().next()).getId();
        assertTrue(id, id.startsWith(PersistenceCDIExtension.BEAN_ID_PREFIX));
        return id;
    }

    private PersistenceUnit unit() {
        final PersistenceUnit unit = new PersistenceUnit(UNIT);
        unit.setJtaDataSource("pcdiClosest");
        unit.setExcludeUnlistedClasses(true);
        return unit;
    }

    private Persistence persistence(final PersistenceUnit unit) {
        final Persistence persistence = new Persistence(unit);
        persistence.setVersion("3.2");
        return persistence;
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
        private EntityManagerFactory factory;

        public boolean managesPerson() {
            return factory.getMetamodel().getManagedTypes().stream()
                    .anyMatch(type -> type.getJavaType() == PersistenceCDIExtensionTest.Person.class);
        }
    }

    @ApplicationScoped
    public static class WebClient {
        @Inject
        private EntityManagerFactory factory;

        @Inject
        private Metamodel metamodel;

        public boolean factoryManagesPerson() {
            return factory.getMetamodel().getManagedTypes().stream()
                    .anyMatch(type -> type.getJavaType() == PersistenceCDIExtensionTest.Person.class);
        }

        public boolean metamodelManagesPerson() {
            return metamodel.getManagedTypes().stream()
                    .anyMatch(type -> type.getJavaType() == PersistenceCDIExtensionTest.Person.class);
        }
    }
}
