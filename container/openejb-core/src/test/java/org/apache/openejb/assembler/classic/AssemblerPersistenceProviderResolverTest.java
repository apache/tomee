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

import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.persistence.DefaultProviderFirstResolver;
import org.junit.Test;

import jakarta.persistence.spi.PersistenceProviderResolver;
import jakarta.persistence.spi.PersistenceProviderResolverHolder;
import java.util.Properties;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The persistence provider resolver the {@link Assembler} installs is JVM wide (TOMEE-4752),
 * so it must not outlive the container.
 */
public class AssemblerPersistenceProviderResolverTest {

    @Test
    public void destroyRestoresThePreviousResolver() throws Exception {
        PersistenceProviderResolverHolder.setPersistenceProviderResolver(null);
        final PersistenceProviderResolver previous = PersistenceProviderResolverHolder.getPersistenceProviderResolver();

        SystemInstance.init(new Properties());
        final Assembler assembler = new Assembler();
        try {
            final PersistenceProviderResolver installed = PersistenceProviderResolverHolder.getPersistenceProviderResolver();
            assertTrue(installed.getClass().getName(), installed instanceof DefaultProviderFirstResolver);
        } finally {
            assembler.destroy();
        }

        assertSame(previous, PersistenceProviderResolverHolder.getPersistenceProviderResolver());
    }
}
