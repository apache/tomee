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
package org.apache.tomee.microprofile.opentelemetry;

import org.apache.openejb.server.cxf.transport.util.CxfContainerClassLoader;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class MPOpenTelemetryFilterRegistrationTest {

    private final CxfContainerClassLoader shared = new CxfContainerClassLoader();
    private ClassLoader original;

    @Before
    public void setUp() {
        original = Thread.currentThread().getContextClassLoader();
    }

    @After
    public void tearDown() {
        shared.clear();
        Thread.currentThread().setContextClassLoader(original);
    }

    @Test
    public void everyApplicationLoadsItsOwnClasses() {
        final Class<?> first = loadExtensionIn(new ApplicationClassLoader());
        final ClassLoader application = new ApplicationClassLoader();
        final Class<?> second = loadExtensionIn(application);

        assertNotSame(first, second);
        assertSame(application, second.getClassLoader());
        assertSame(shared, Thread.currentThread().getContextClassLoader());
    }

    @Test
    public void restoresTheClassLoaderAfterFailures() {
        shared.tccl(new ApplicationClassLoader());
        Thread.currentThread().setContextClassLoader(shared);

        assertThrows(IllegalStateException.class, () -> MPOpenTelemetryFilterRegistration.withApplicationClassLoader(() -> {
            throw new IllegalStateException("no CDI container");
        }));

        assertSame(shared, Thread.currentThread().getContextClassLoader());
    }

    @Test
    public void keepsOtherClassLoaders() {
        final ClassLoader application = new ApplicationClassLoader();
        Thread.currentThread().setContextClassLoader(application);

        assertSame(application, MPOpenTelemetryFilterRegistration.withApplicationClassLoader(
                () -> Thread.currentThread().getContextClassLoader()));
    }

    private Class<?> loadExtensionIn(final ClassLoader application) {
        shared.tccl(application);
        Thread.currentThread().setContextClassLoader(shared);
        return MPOpenTelemetryFilterRegistration.withApplicationClassLoader(() -> {
            try {
                // the way ServiceLoader loads the providers
                return Class.forName(Extension.class.getName(), false, Thread.currentThread().getContextClassLoader());
            } catch (final ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    public static class Extension {
    }

    /**
     * Defines its own copy of the extension, like a web application does.
     */
    private static class ApplicationClassLoader extends ClassLoader {

        private ApplicationClassLoader() {
            super(MPOpenTelemetryFilterRegistrationTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
            if (!Extension.class.getName().equals(name)) {
                return super.loadClass(name, resolve);
            }

            final Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (final InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                final byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (final IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }
}
