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

import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.PersistenceUnitInfo;
import org.apache.openejb.OpenEJBRuntimeException;
import org.apache.openejb.assembler.classic.EntityManagerFactoryCallable;
import org.apache.openejb.assembler.classic.ReloadableEntityManagerFactory;
import org.apache.openjpa.persistence.OpenJPAEntityManagerFactory;
import org.apache.openjpa.persistence.PersistenceProviderImpl;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * TOMEE-4653: the Platform TCK entities live in {@code com.sun.ts.*}. The class file transformer registered for a
 * persistence unit skipped them as "server" classes, so EclipseLink never wove them, fell back to deferred change
 * detection and rejected the TCK's coffee entity with id 0 ("Null or zero primary key encountered in UnitOfWork
 * clone"). Classes defined by the persistence unit's own class loader must reach the provider, unless that loader is
 * the container one (embedded container), which also defines the server classes.
 */
public class PersistenceClassFileTransformerTest {
    private static final byte[] ORIGINAL = {1, 2, 3};
    private static final byte[] TRANSFORMED = {4, 5, 6};

    private final List<String> transformedClasses = new ArrayList<>();
    private URLClassLoader persistenceUnitLoader;
    private URLClassLoader otherLoader;
    private ClassFileTransformer transformer;

    @Before
    public void registerTransformer() {
        persistenceUnitLoader = new URLClassLoader(new URL[0], getClass().getClassLoader());
        otherLoader = new URLClassLoader(new URL[0], getClass().getClassLoader());

        final CapturingClassLoaderHandler handler = new CapturingClassLoaderHandler();
        final PersistenceUnitInfoImpl unitInfo = new PersistenceUnitInfoImpl(handler);
        unitInfo.setId("tomee-4653");
        unitInfo.setClassLoader(persistenceUnitLoader);
        unitInfo.addTransformer(new RecordingClassTransformer());

        transformer = handler.getTransformer();
        assertNotNull(transformer);
        assertSame(persistenceUnitLoader, handler.getClassLoader());
    }

    @After
    public void closeLoaders() throws IOException {
        persistenceUnitLoader.close();
        otherLoader.close();
    }

    @Test
    public void failedEagerFactoryCreationRemovesRegisteredTransformer() {
        final CapturingClassLoaderHandler handler = new CapturingClassLoaderHandler();
        final PersistenceUnitInfoImpl unitInfo = new PersistenceUnitInfoImpl(handler);
        unitInfo.setId("failed-unit");
        unitInfo.setClassLoader(persistenceUnitLoader);
        unitInfo.setProperties(new Properties());
        unitInfo.setPersistenceProviderClassName(FailingProvider.class.getName());
        final EntityManagerFactoryCallable callable = new EntityManagerFactoryCallable(
                unitInfo.getPersistenceProviderClassName(), unitInfo, persistenceUnitLoader, Map.of(), false);

        final OpenEJBRuntimeException failure = assertThrows(OpenEJBRuntimeException.class,
                () -> new ReloadableEntityManagerFactory(persistenceUnitLoader, callable, unitInfo));
        assertEquals("failed after registration", failure.getCause().getMessage());
        assertNull(handler.getTransformer());
    }

    public static class FailingProvider extends PersistenceProviderImpl {
        @Override
        public OpenJPAEntityManagerFactory createContainerEntityManagerFactory(final PersistenceUnitInfo info, final Map properties) {
            info.addTransformer((loader, name, type, domain, bytes) -> null);
            throw new IllegalStateException("failed after registration");
        }
    }

    @Test
    public void applicationClassInServerLookingPackageIsTransformed() throws IllegalClassFormatException {
        final byte[] result = transform(persistenceUnitLoader, "com/sun/ts/tests/ejb30/lite/tx/cm/common/CoffeeEJBLite");

        assertArrayEquals(TRANSFORMED, result);
        assertEquals(List.of("com.sun.ts.tests.ejb30.lite.tx.cm.common.CoffeeEJBLite"), transformedClasses);
    }

    @Test
    public void serverLookingClassOfAnotherLoaderIsSkipped() throws IllegalClassFormatException {
        assertArrayEquals(ORIGINAL, transform(otherLoader, "com/sun/ts/tests/ejb30/lite/tx/cm/common/CoffeeEJBLite"));
        assertArrayEquals(ORIGINAL, transform(otherLoader, "org/apache/catalina/Context"));
        assertTrue(transformedClasses.isEmpty());
    }

    @Test
    public void bootstrapClassIsSkipped() throws IllegalClassFormatException {
        assertArrayEquals(ORIGINAL, transform(null, "com/sun/management/GarbageCollectorMXBean"));
        assertArrayEquals(ORIGINAL, transform(null, "java/lang/String"));
        assertTrue(transformedClasses.isEmpty());
    }

    @Test
    public void applicationPackageIsTransformedWhateverTheLoader() throws IllegalClassFormatException {
        assertArrayEquals(TRANSFORMED, transform(otherLoader, "org/superbiz/Coffee"));
        assertArrayEquals(TRANSFORMED, transform(persistenceUnitLoader, "org/superbiz/Coffee"));
        assertEquals(List.of("org.superbiz.Coffee", "org.superbiz.Coffee"), transformedClasses);
    }

    @Test
    public void persistenceUnitSharingTheContainerLoaderKeepsSkippingServerClasses() throws IllegalClassFormatException {
        final ClassLoader containerLoader = PersistenceUnitInfoImpl.class.getClassLoader();
        final ClassFileTransformer embedded = new PersistenceUnitInfoImpl.PersistenceClassFileTransformer(new RecordingClassTransformer(), containerLoader);

        assertArrayEquals(ORIGINAL, embedded.transform(containerLoader, "org/apache/xbean/finder/filter/Filters", null, null, ORIGINAL));
        assertArrayEquals(ORIGINAL, embedded.transform(containerLoader, "com/sun/ts/tests/ejb30/lite/tx/cm/common/CoffeeEJBLite", null, null, ORIGINAL));
        assertArrayEquals(TRANSFORMED, embedded.transform(containerLoader, "org/superbiz/Coffee", null, null, ORIGINAL));
        assertEquals(List.of("org.superbiz.Coffee"), transformedClasses);
    }

    private byte[] transform(final ClassLoader loader, final String className) throws IllegalClassFormatException {
        return transformer.transform(loader, className, null, null, ORIGINAL);
    }

    private class RecordingClassTransformer implements ClassTransformer {
        @Override
        public byte[] transform(final ClassLoader loader, final String className, final Class<?> classBeingRedefined,
                                final ProtectionDomain protectionDomain, final byte[] classfileBuffer) {
            transformedClasses.add(className);
            return TRANSFORMED;
        }
    }

    private static class CapturingClassLoaderHandler implements PersistenceClassLoaderHandler {
        private String registeredUnitId;
        private ClassFileTransformer transformer;
        private ClassLoader classLoader;

        @Override
        public void addTransformer(final String unitId, final ClassLoader classLoader, final ClassFileTransformer classFileTransformer) {
            registeredUnitId = unitId;
            this.classLoader = classLoader;
            this.transformer = classFileTransformer;
        }

        @Override
        public void destroy(final String unitId) {
            assertEquals(registeredUnitId, unitId);
            transformer = null;
            classLoader = null;
        }

        @Override
        public ClassLoader getNewTempClassLoader(final ClassLoader classLoader) {
            return classLoader;
        }

        public ClassFileTransformer getTransformer() {
            return transformer;
        }

        public ClassLoader getClassLoader() {
            return classLoader;
        }
    }
}
