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

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.persistence.Cache;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.SchemaManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.spi.PersistenceUnitTransactionType;
import jakarta.transaction.TransactionScoped;
import org.apache.openejb.AppContext;
import org.apache.openejb.JndiConstants;
import org.apache.openejb.assembler.classic.AppInfo;
import org.apache.openejb.assembler.classic.PersistenceUnitInfo;
import org.apache.openejb.cdi.OpenEJBLifecycle;
import org.apache.openejb.cdi.QualifierFactory;
import org.apache.openejb.cdi.WebappWebBeansContext;
import org.apache.openejb.core.WebContext;
import org.apache.openejb.loader.SystemInstance;
import org.apache.openejb.persistence.JtaEntityManager;
import org.apache.openejb.persistence.JtaEntityManagerRegistry;
import org.apache.openejb.spi.ContainerSystem;
import org.apache.openejb.util.LogCategory;
import org.apache.openejb.util.Logger;
import org.apache.webbeans.config.WebBeansContext;

import javax.naming.NamingException;
import java.lang.annotation.Annotation;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Registers the beans the Jakarta EE 11 Platform specification requires for each persistence
 * unit ("Jakarta Persistence &amp; Jakarta Context and Dependency Injection (CDI) Integration"):
 * <ul>
 *   <li>an {@link EntityManagerFactory} bean, {@code @ApplicationScoped}, named after the unit;</li>
 *   <li>an {@link EntityManager} bean, container-managed (the same {@link JtaEntityManager} a
 *       {@code @PersistenceContext} gets), in the scope given by the {@code <scope>} element of
 *       {@code persistence.xml}, {@code @TransactionScoped} when there is none;</li>
 *   <li>{@code @Dependent} {@link CriteriaBuilder}, {@link PersistenceUnitUtil}, {@link Cache},
 *       {@link SchemaManager} and {@link Metamodel} beans obtained from the factory's getters.</li>
 * </ul>
 * All of them carry the {@code <qualifier>} elements of the unit, or {@code @Default} when the unit
 * declares none. The beans delegate to the factory TomEE created and bound for the unit, so they
 * work with any persistence provider.
 *
 * <p>Deviations, all to stay compatible with existing applications:
 * <ul>
 *   <li>a bean is not registered when the application already provides a bean of the same type and
 *       qualifiers, typically a {@code @Produces @PersistenceContext EntityManager} producer;</li>
 *   <li>no {@code EntityManager} bean is registered for a {@code RESOURCE_LOCAL} unit: a
 *       container-managed entity manager is a JTA one, and TomEE does not inject
 *       {@code @PersistenceContext} for such units either;</li>
 *   <li>the registration can be switched off with the {@value #ACTIVATION_PROPERTY} property set to
 *       {@code false} on the unit, the application or the system.</li>
 * </ul>
 *
 * <p>In an EAR the application-level CDI container gets the beans of the units outside the web
 * modules, and each web module's container the beans of its own units; the web module containers
 * inherit the application-level beans.
 */
public class PersistenceCDIExtension implements Extension {

    public static final String ACTIVATION_PROPERTY = "tomee.jpa.cdi.beans";

    private static final Logger LOGGER = Logger.getInstance(LogCategory.OPENEJB_CDI, PersistenceCDIExtension.class);

    private final QualifierFactory qualifierFactory = new QualifierFactory();

    public void registerBeans(@Observes final AfterBeanDiscovery afterBeanDiscovery, final BeanManager beanManager) {
        final AppInfo appInfo = OpenEJBLifecycle.CURRENT_APP_INFO.get();
        if (appInfo == null || appInfo.persistenceUnits.isEmpty()
                || !isActive(appInfo.properties.getProperty(ACTIVATION_PROPERTY))) {
            return;
        }

        final ModuleScope moduleScope = findModuleScope();
        if (moduleScope == null) {
            return;
        }

        final ClassLoader loader = Thread.currentThread().getContextClassLoader();
        final Map<Set<Annotation>, String> unitsByQualifiers = new HashMap<>();
        for (final PersistenceUnitInfo unitInfo : appInfo.persistenceUnits) {
            if (!moduleScope.isVisible(appInfo, unitInfo)
                    || !isActive(unitInfo.properties.getProperty(ACTIVATION_PROPERTY))) {
                continue;
            }

            final String owner = "persistence unit " + unitInfo.name;
            final Set<Annotation> qualifiers;
            if (unitInfo.qualifiers.isEmpty()) {
                qualifiers = Set.of(Default.Literal.INSTANCE);
            } else {
                qualifiers = qualifierFactory.createQualifiers(unitInfo.qualifiers, owner, loader, afterBeanDiscovery);
                if (qualifiers == null) {
                    continue;
                }
            }

            final Class<? extends Annotation> entityManagerScope = findEntityManagerScope(unitInfo, owner, loader, beanManager, afterBeanDiscovery);
            if (entityManagerScope == null) {
                continue;
            }

            final String sameQualifiers = unitsByQualifiers.putIfAbsent(qualifiers, unitInfo.name);
            if (sameQualifiers != null) {
                LOGGER.warning("Persistence units " + sameQualifiers + " and " + unitInfo.name + " have the same CDI qualifiers "
                        + qualifiers + ", injecting their beans with these qualifiers is ambiguous");
            }

            LOGGER.debug("Registering CDI beans for persistence unit " + unitInfo.name + " with qualifiers " + qualifiers);
            new UnitBeans(unitInfo, qualifiers, afterBeanDiscovery, beanManager).register(entityManagerScope);
        }
    }

    private boolean isActive(final String value) {
        final String effective = value != null ? value : SystemInstance.get().getProperty(ACTIVATION_PROPERTY, "true");
        return !"false".equalsIgnoreCase(effective.trim());
    }

    /**
     * Resolves the {@code <scope>} of the unit, {@code @TransactionScoped} when there is none.
     *
     * @return {@code null} if the scope is invalid, in which case a definition error has been reported
     */
    private Class<? extends Annotation> findEntityManagerScope(final PersistenceUnitInfo unitInfo,
                                                               final String owner,
                                                               final ClassLoader loader,
                                                               final BeanManager beanManager,
                                                               final AfterBeanDiscovery afterBeanDiscovery) {
        if (unitInfo.scope == null) {
            return TransactionScoped.class;
        }

        final Class<?> scopeClass;
        try {
            scopeClass = loader.loadClass(unitInfo.scope);
        } catch (final ClassNotFoundException | LinkageError e) {
            afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Scope class " + unitInfo.scope
                    + " for " + owner + " cannot be loaded", e));
            return null;
        }

        if (!scopeClass.isAnnotation() || !beanManager.isScope(scopeClass.asSubclass(Annotation.class))) {
            afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Scope " + unitInfo.scope
                    + " for " + owner + " is not a CDI scope annotation"));
            return null;
        }
        return scopeClass.asSubclass(Annotation.class);
    }

    /**
     * Finds which persistence units the CDI container being started is responsible for.
     *
     * @return {@code null} when it cannot be determined, in which case no bean is registered
     */
    private ModuleScope findModuleScope() {
        final WebBeansContext webBeansContext;
        try {
            webBeansContext = WebBeansContext.currentInstance();
        } catch (final RuntimeException re) {
            return null;
        }

        if (!WebappWebBeansContext.class.isInstance(webBeansContext)) {
            return new ModuleScope(null);
        }

        // the container of a web module of an EAR
        final ContainerSystem containerSystem = SystemInstance.get().getComponent(ContainerSystem.class);
        if (containerSystem != null) {
            for (final AppContext appContext : containerSystem.getAppContexts()) {
                for (final WebContext webContext : appContext.getWebContexts()) {
                    if (webContext.getWebbeansContext() == webBeansContext) {
                        return new ModuleScope(webContext.getId());
                    }
                }
            }
        }

        LOGGER.warning("Can't find the web module of the CDI container being started, "
                + "no CDI bean is registered for its persistence units");
        return null;
    }

    /**
     * The units handled by a CDI container: all units outside web modules for the application
     * container (all units for a standalone web application), the units of the web module for the
     * container of a web module of an EAR.
     */
    private final class ModuleScope {
        private final String webappId;

        private ModuleScope(final String webappId) {
            this.webappId = webappId;
        }

        private boolean isVisible(final AppInfo appInfo, final PersistenceUnitInfo unitInfo) {
            if (webappId == null) {
                return appInfo.webAppAlone || unitInfo.webappName == null;
            }
            return webappId.equals(unitInfo.webappName);
        }
    }

    /**
     * The beans of one persistence unit.
     */
    private final class UnitBeans {
        private final PersistenceUnitInfo unitInfo;
        private final Set<Annotation> qualifiers;
        private final Annotation[] beanQualifiers;
        private final AfterBeanDiscovery afterBeanDiscovery;
        private final BeanManager beanManager;

        private UnitBeans(final PersistenceUnitInfo unitInfo, final Set<Annotation> qualifiers,
                          final AfterBeanDiscovery afterBeanDiscovery, final BeanManager beanManager) {
            this.unitInfo = unitInfo;
            this.qualifiers = qualifiers;
            this.afterBeanDiscovery = afterBeanDiscovery;
            this.beanManager = beanManager;

            final Set<Annotation> all = new LinkedHashSet<>(qualifiers);
            all.add(Any.Literal.INSTANCE);
            this.beanQualifiers = all.toArray(new Annotation[0]);
        }

        private void register(final Class<? extends Annotation> entityManagerScope) {
            if (isFree(EntityManagerFactory.class)) {
                afterBeanDiscovery.addBean()
                        .id(id(EntityManagerFactory.class))
                        .beanClass(EntityManagerFactory.class)
                        .types(Object.class, EntityManagerFactory.class)
                        .qualifiers(beanQualifiers)
                        .scope(ApplicationScoped.class)
                        .name(unitInfo.name)
                        .createWith(creationalContext -> entityManagerFactory());
            }

            if (isJta()) {
                if (isFree(EntityManager.class)) {
                    afterBeanDiscovery.addBean()
                            .id(id(EntityManager.class))
                            .beanClass(EntityManager.class)
                            .types(Object.class, EntityManager.class)
                            .qualifiers(beanQualifiers)
                            .scope(entityManagerScope)
                            .createWith(creationalContext -> entityManager());
                }
            } else {
                LOGGER.info("Persistence unit " + unitInfo.name + " is a RESOURCE_LOCAL one, "
                        + "no container-managed EntityManager CDI bean is registered for it");
            }

            addFactoryAccessor(CriteriaBuilder.class, EntityManagerFactory::getCriteriaBuilder);
            addFactoryAccessor(PersistenceUnitUtil.class, EntityManagerFactory::getPersistenceUnitUtil);
            addFactoryAccessor(Cache.class, EntityManagerFactory::getCache);
            addFactoryAccessor(SchemaManager.class, EntityManagerFactory::getSchemaManager);
            addFactoryAccessor(Metamodel.class, EntityManagerFactory::getMetamodel);
        }

        private <T> void addFactoryAccessor(final Class<T> type, final Function<EntityManagerFactory, T> getter) {
            if (!isFree(type)) {
                return;
            }
            // resolved through the factory on each creation, so a reloaded factory is honoured by new instances
            afterBeanDiscovery.addBean()
                    .id(id(type))
                    .beanClass(type)
                    .types(Object.class, type)
                    .qualifiers(beanQualifiers)
                    .scope(Dependent.class)
                    .createWith(creationalContext -> getter.apply(entityManagerFactory()));
        }

        /**
         * Keeps a bean the application already provides with the same type and qualifiers,
         * {@code @Produces @PersistenceContext EntityManager em;} being the common case.
         */
        private boolean isFree(final Class<?> type) {
            if (beanManager.getBeans(type, qualifiers.toArray(new Annotation[0])).isEmpty()) {
                return true;
            }
            LOGGER.info("The application provides a " + type.getName() + " bean with qualifiers " + qualifiers
                    + ", not registering the one of persistence unit " + unitInfo.name);
            return false;
        }

        private boolean isJta() {
            return unitInfo.transactionType == null
                    || PersistenceUnitTransactionType.JTA.name().equals(unitInfo.transactionType);
        }

        private String id(final Class<?> type) {
            return "tomee.jpa." + type.getName() + "#" + unitInfo.id;
        }

        private EntityManager entityManager() {
            final JtaEntityManagerRegistry registry = SystemInstance.get().getComponent(JtaEntityManagerRegistry.class);
            if (registry == null) {
                throw new IllegalStateException("No JtaEntityManagerRegistry available for persistence unit " + unitInfo.name);
            }
            return new JtaEntityManager(unitInfo.name, registry, entityManagerFactory(), null, false, null);
        }

        private EntityManagerFactory entityManagerFactory() {
            final ContainerSystem containerSystem = SystemInstance.get().getComponent(ContainerSystem.class);
            if (containerSystem == null) {
                throw new IllegalStateException("ContainerSystem is not available");
            }

            final Object instance;
            try {
                instance = containerSystem.getJNDIContext().lookup(JndiConstants.PERSISTENCE_UNIT_NAMING_CONTEXT + unitInfo.id);
            } catch (final NamingException e) {
                throw new IllegalStateException("Unable to find the EntityManagerFactory of persistence unit " + unitInfo.name, e);
            }
            if (!EntityManagerFactory.class.isInstance(instance)) {
                throw new IllegalStateException("Persistence unit " + unitInfo.name + " is bound to "
                        + (instance == null ? "null" : instance.getClass().getName()) + ", not an EntityManagerFactory");
            }
            return EntityManagerFactory.class.cast(instance);
        }
    }
}
