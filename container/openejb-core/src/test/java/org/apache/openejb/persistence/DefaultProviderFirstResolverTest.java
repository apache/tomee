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

import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.loader.Files;
import org.apache.openejb.loader.IO;
import org.apache.openejb.loader.Options;
import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.testing.Module;
import org.junit.Test;
import org.junit.runner.RunWith;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.spi.LoadState;
import jakarta.persistence.spi.PersistenceProvider;
import jakarta.persistence.spi.PersistenceProviderResolver;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.ProviderUtil;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A persistence unit without a {@code <provider>} that the application bootstraps through
 * {@link Persistence} must get the container's default provider, even when the class loader
 * lists another provider first (TOMEE-4752: OpenJPA instead of EclipseLink on TomEE Plume).
 */
@RunWith(ApplicationComposer.class)
public class DefaultProviderFirstResolverTest {

    private static final String SERVICE = "META-INF/services/" + PersistenceProvider.class.getName();

    @Module
    public EjbJar app() {
        return new EjbJar();
    }

    @Test
    public void bootstrapUsesTheDefaultProviderForAUnitWithoutProvider() throws Exception {
        final File root = Files.tmpdir();
        try {
            final File metaInf = Files.mkdirs(new File(root, "META-INF"));
            IO.writeString(new File(metaInf, "persistence.xml"),
                "<persistence xmlns=\"https://jakarta.ee/xml/ns/persistence\" version=\"3.0\">\n"
                    + "  <persistence-unit name=\"bootstrapped-without-provider\" transaction-type=\"RESOURCE_LOCAL\">\n"
                    + "    <exclude-unlisted-classes>true</exclude-unlisted-classes>\n"
                    + "    <properties>\n"
                    + "      <property name=\"jakarta.persistence.jdbc.driver\" value=\"org.hsqldb.jdbcDriver\"/>\n"
                    + "      <property name=\"jakarta.persistence.jdbc.url\" value=\"jdbc:hsqldb:mem:DefaultProviderFirstResolverTest\"/>\n"
                    + "    </properties>\n"
                    + "  </persistence-unit>\n"
                    + "</persistence>\n");
            final File services = Files.mkdirs(new File(metaInf, "services"));
            IO.writeString(new File(services, PersistenceProvider.class.getName()), AnyUnitProvider.class.getName());

            final Thread thread = Thread.currentThread();
            final ClassLoader previous = thread.getContextClassLoader();
            try (final URLClassLoader loader = new ServicesFirstClassLoader(root.toURI().toURL(), previous)) {
                thread.setContextClassLoader(loader);

                // precondition: like the TomEE lib directory on some file systems, the loader
                // lists a provider which accepts any unit before the default one
                assertEquals(AnyUnitProvider.class, ServiceLoader.load(PersistenceProvider.class, loader).iterator().next().getClass());

                final EntityManagerFactory emf = Persistence.createEntityManagerFactory("bootstrapped-without-provider");
                try {
                    assertFalse("the unit went to a provider listed before the default one", Proxy.isProxyClass(emf.getClass()));
                    // openejb-core defaults to OpenJPA
                    assertTrue(emf.getClass().getName(), emf.getClass().getName().startsWith("org.apache.openjpa."));
                } finally {
                    emf.close();
                }
            } finally {
                thread.setContextClassLoader(previous);
            }
        } finally {
            Files.delete(root);
        }
    }

    @Test
    public void providersOfTheApplicationKeepTheirPrecedence() throws Exception {
        try (final URLClassLoader application = new URLClassLoader(new URL[0], getClass().getClassLoader())) {
            final PersistenceProvider applicationProvider = (PersistenceProvider) Proxy.newProxyInstance(
                application, new Class<?>[]{PersistenceProvider.class}, (proxy, method, args) -> null);
            final PersistenceProvider otherContainerProvider = new AnyUnitProvider();
            final PersistenceProvider defaultProvider = new org.apache.openjpa.persistence.PersistenceProviderImpl();
            final List<PersistenceProvider> listed = List.of(applicationProvider, otherContainerProvider, defaultProvider);

            final DefaultProviderFirstResolver resolver = new DefaultProviderFirstResolver(new PersistenceProviderResolver() {
                @Override
                public List<PersistenceProvider> getPersistenceProviders() {
                    return listed;
                }

                @Override
                public void clearCachedProviders() {
                    // no-op
                }
            });

            assertEquals(List.of(applicationProvider, defaultProvider, otherContainerProvider), resolver.getPersistenceProviders());
        }
    }

    @Test
    public void lookupHonoursTheConfiguredProviderWithoutLogging() {
        final PersistenceProvider defaultProvider = new org.apache.openjpa.persistence.PersistenceProviderImpl();
        final PersistenceProvider configuredProvider = new AnyUnitProvider();
        final List<PersistenceProvider> listed = List.of(defaultProvider, configuredProvider);
        final DefaultProviderFirstResolver resolver = new DefaultProviderFirstResolver(new PersistenceProviderResolver() {
            @Override
            public List<PersistenceProvider> getPersistenceProviders() {
                return listed;
            }

            @Override
            public void clearCachedProviders() {
                // no-op
            }
        });

        final SystemInstance system = SystemInstance.get();
        final Options options = system.getOptions();
        final Options.Log previousLogger = options.getLogger();
        final String previousProvider = system.getProperty("jakarta.persistence.provider");
        final RecordingLog log = new RecordingLog();
        options.setLogger(log);
        system.setProperty("jakarta.persistence.provider", AnyUnitProvider.class.getName());
        try {
            for (int i = 0; i < 5; i++) {
                assertEquals(List.of(configuredProvider, defaultProvider), resolver.getPersistenceProviders());
            }
            assertEquals("provider lookups logged: " + log.messages, List.of(), log.messages);
        } finally {
            options.setLogger(previousLogger);
            if (previousProvider == null) {
                system.getProperties().remove("jakarta.persistence.provider");
            } else {
                system.setProperty("jakarta.persistence.provider", previousProvider);
            }
        }
    }

    /**
     * Records every message the options log, at any level.
     */
    private static class RecordingLog implements Options.Log {

        private final List<String> messages = new ArrayList<>();

        @Override
        public boolean isDebugEnabled() {
            return true;
        }

        @Override
        public boolean isInfoEnabled() {
            return true;
        }

        @Override
        public boolean isWarningEnabled() {
            return true;
        }

        @Override
        public void warning(final String message, final Throwable t) {
            messages.add(message);
        }

        @Override
        public void warning(final String message) {
            messages.add(message);
        }

        @Override
        public void debug(final String message, final Throwable t) {
            messages.add(message);
        }

        @Override
        public void debug(final String message) {
            messages.add(message);
        }

        @Override
        public void info(final String message, final Throwable t) {
            messages.add(message);
        }

        @Override
        public void info(final String message) {
            messages.add(message);
        }
    }

    /**
     * Lists its own provider configuration before the ones of the parent, as an unsorted
     * directory listing can do for the jars of the TomEE lib directory.
     */
    private static class ServicesFirstClassLoader extends URLClassLoader {

        private ServicesFirstClassLoader(final URL root, final ClassLoader parent) {
            super(new URL[]{root}, parent);
        }

        @Override
        public Enumeration<URL> getResources(final String name) throws IOException {
            if (!SERVICE.equals(name)) {
                return super.getResources(name);
            }
            final List<URL> urls = new ArrayList<>(Collections.list(findResources(name)));
            urls.addAll(Collections.list(getParent().getResources(name)));
            return Collections.enumeration(urls);
        }
    }

    /**
     * Accepts every persistence unit which names no provider, as OpenJPA and EclipseLink both do.
     */
    public static class AnyUnitProvider implements PersistenceProvider {

        @Override
        public EntityManagerFactory createEntityManagerFactory(final String emName, final Map<?, ?> map) {
            return (EntityManagerFactory) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{EntityManagerFactory.class}, (proxy, method, args) -> null);
        }

        @Override
        public EntityManagerFactory createEntityManagerFactory(final PersistenceConfiguration configuration) {
            return null;
        }

        @Override
        public EntityManagerFactory createContainerEntityManagerFactory(final PersistenceUnitInfo info, final Map<?, ?> map) {
            return null;
        }

        @Override
        public void generateSchema(final PersistenceUnitInfo info, final Map<?, ?> map) {
            // no-op
        }

        @Override
        public boolean generateSchema(final String persistenceUnitName, final Map<?, ?> map) {
            return false;
        }

        @Override
        public ProviderUtil getProviderUtil() {
            return new ProviderUtil() {
                @Override
                public LoadState isLoadedWithoutReference(final Object entity, final String attributeName) {
                    return LoadState.UNKNOWN;
                }

                @Override
                public LoadState isLoadedWithReference(final Object entity, final String attributeName) {
                    return LoadState.UNKNOWN;
                }

                @Override
                public LoadState isLoaded(final Object entity) {
                    return LoadState.UNKNOWN;
                }
            };
        }
    }
}
