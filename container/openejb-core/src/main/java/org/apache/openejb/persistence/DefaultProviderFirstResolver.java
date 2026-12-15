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

import org.apache.openejb.loader.SystemInstance;

import jakarta.persistence.spi.PersistenceProvider;
import jakarta.persistence.spi.PersistenceProviderResolver;
import java.util.ArrayList;
import java.util.List;

/**
 * Orders the persistence providers {@link jakarta.persistence.Persistence} bootstraps with
 * so that, among the providers the container ships, the one it uses for a persistence unit
 * without a {@code <provider>} comes first.
 *
 * <p>{@code Persistence.createEntityManagerFactory} hands the persistence unit to each provider
 * in turn and keeps the first factory it gets. A unit that names no provider is accepted by
 * every provider, so without this ordering the provider depends on the order in which the class
 * loader lists {@code META-INF/services/jakarta.persistence.spi.PersistenceProvider}. For the
 * TomEE {@code lib} directory that is the unsorted directory listing of the file system, so a
 * distribution shipping OpenJPA and EclipseLink (Plume) bootstrapped such a unit with either one
 * depending on the machine.</p>
 *
 * <p>The preferred provider is the one the container itself defaults to: the
 * {@code jakarta.persistence.provider} option when set, otherwise
 * {@link PersistenceBootstrap#DEFAULT_PROVIDER}. It moves in front of the first provider loaded by
 * the container class loader; providers an application ships itself, which the class loader lists
 * before the container ones, keep their precedence, and all other providers keep their relative order.
 * On a flat classpath (embedded container, tests) every provider is a container one, so the default
 * provider comes first there too, as it does for container managed units.</p>
 *
 * <p>The {@link org.apache.openejb.assembler.classic.Assembler} installs it while the container runs
 * and restores the previous resolver when it is destroyed.</p>
 */
public class DefaultProviderFirstResolver implements PersistenceProviderResolver {

    private static final String PROVIDER_PROP = "jakarta.persistence.provider";

    private final PersistenceProviderResolver delegate;

    public DefaultProviderFirstResolver(final PersistenceProviderResolver delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<PersistenceProvider> getPersistenceProviders() {
        final List<PersistenceProvider> providers = delegate.getPersistenceProviders();
        final String preferred = preferredProvider();
        final ClassLoader container = DefaultProviderFirstResolver.class.getClassLoader();

        int firstContainerProvider = -1;
        int preferredProvider = -1;
        for (int i = 0; i < providers.size(); i++) {
            final Class<?> type = providers.get(i).getClass();
            if (firstContainerProvider < 0 && type.getClassLoader() == container) {
                firstContainerProvider = i;
            }
            if (preferredProvider < 0 && type.getName().equals(preferred)) {
                preferredProvider = i;
            }
        }
        if (firstContainerProvider < 0 || preferredProvider <= firstContainerProvider) {
            return providers;
        }

        final List<PersistenceProvider> ordered = new ArrayList<>(providers);
        ordered.add(firstContainerProvider, ordered.remove(preferredProvider));
        return ordered;
    }

    /**
     * Resolves the {@code jakarta.persistence.provider} option the way
     * {@link SystemInstance#getOptions()} does (container properties, then system properties,
     * then the default), but without its logging: this runs on every provider lookup and the
     * options log every value they find at INFO.
     */
    private String preferredProvider() {
        final String configured = SystemInstance.get().getProperty(PROVIDER_PROP);
        if (configured != null) {
            return configured;
        }
        return System.getProperty(PROVIDER_PROP, PersistenceBootstrap.DEFAULT_PROVIDER);
    }

    @Override
    public void clearCachedProviders() {
        delegate.clearCachedProviders();
    }
}
