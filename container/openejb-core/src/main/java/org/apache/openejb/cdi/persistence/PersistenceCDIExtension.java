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
import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.event.Observes;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.PassivationCapable;
import jakarta.enterprise.inject.spi.configurator.BeanConfigurator;
import jakarta.interceptor.Interceptor;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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
 * declares none. The utility beans use the application's matching factory bean when present,
 * otherwise the factory TomEE created and bound for the unit.
 *
 * <p>When the application provides the {@code EntityManagerFactory} bean of a unit's qualifiers, the
 * beans of the unit no longer all come from the same factory, as the specification words them:
 * <ul>
 *   <li>the utility beans call "the appropriate getter method of the {@code EntityManagerFactory}
 *       bean", so they use the application's factory bean. A {@code @Dependent} factory bean is
 *       destroyed with the utility bean it was obtained for;</li>
 *   <li>the {@code EntityManager} bean is still registered, "for each persistence unit", and stays the
 *       container-managed entity manager of the unit: only the factory TomEE bound for the unit lets it
 *       take part in the transaction and share its persistence context with the
 *       {@code @PersistenceContext} entity managers of the unit. An application whose factory bean is
 *       not the unit's one provides its own {@code EntityManager} bean too.</li>
 * </ul>
 *
 * <p>Deviations, all to stay compatible with existing applications:
 * <ul>
 *   <li>a bean is not registered when the application already provides a bean of the same type and
 *       qualifiers, typically a {@code @Produces @PersistenceContext EntityManager} producer;</li>
 *   <li>no {@code EntityManager} bean is registered for a {@code RESOURCE_LOCAL} unit: a
 *       container-managed entity manager is a JTA one, and TomEE does not inject
 *       {@code @PersistenceContext} for such units either;</li>
 *   <li>the {@code EntityManagerFactory} bean gets no name when the unit name is shared by another
 *       unit of the same container (units of different modules of an EAR may have the same name) or
 *       clashes with the name of a bean known when this extension runs, since a duplicate or
 *       {@code x.y}/{@code x} EL name is a deployment error;</li>
 *   <li>the registration can be switched off with the {@value #ACTIVATION_PROPERTY} property set to
 *       {@code false} on the unit, the application or the system.</li>
 * </ul>
 *
 * <p>Known limitations:
 * <ul>
 *   <li>the {@code jakarta.persistence.qualifiers} and {@code jakarta.persistence.scope} properties,
 *       which the specification allows to override {@code <qualifier>} and {@code <scope>}, are not
 *       supported;</li>
 *   <li>the check for application-provided beans, and for bean name clashes, sees the discovered
 *       beans and the beans other extensions added with {@link AfterBeanDiscovery#addBean(Bean)} in an
 *       {@code AfterBeanDiscovery} observer running before this one (this observer has a late
 *       priority), but not the beans other extensions add with {@link AfterBeanDiscovery#addBean()}
 *       configurators, which the CDI container only deploys after all observers ran.</li>
 * </ul>
 *
 * <p>In an EAR the application-level CDI container gets the beans of the units outside the web
 * modules, and each web module's container the beans of its own units; the web module containers
 * inherit the application-level beans. The closest unit wins: a unit of a web module gets its beans
 * even when an application-level unit has the same qualifiers, and the web module's beans hide the
 * inherited ones.
 */
public class PersistenceCDIExtension implements Extension {

    public static final String ACTIVATION_PROPERTY = "tomee.jpa.cdi.beans";

    /**
     * Prefix of the {@link PassivationCapable#getId() id} of the beans this extension registers.
     */
    public static final String BEAN_ID_PREFIX = "tomee.jpa.";

    private static final Logger LOGGER = Logger.getInstance(LogCategory.OPENEJB_CDI, PersistenceCDIExtension.class);

    private final QualifierFactory qualifierFactory = new QualifierFactory();

    public void registerBeans(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER + 1000) final AfterBeanDiscovery afterBeanDiscovery,
                              final BeanManager beanManager) {
        final AppInfo appInfo = OpenEJBLifecycle.CURRENT_APP_INFO.get();
        if (appInfo == null || appInfo.persistenceUnits.isEmpty()
                || !isActive(appInfo.properties.getProperty(ACTIVATION_PROPERTY))) {
            return;
        }

        final ModuleScope moduleScope = findModuleScope();
        if (moduleScope == null) {
            return;
        }

        final List<PersistenceUnitInfo> units = new ArrayList<>();
        for (final PersistenceUnitInfo unitInfo : appInfo.persistenceUnits) {
            if (moduleScope.isVisible(appInfo, unitInfo) && isActive(unitInfo.properties.getProperty(ACTIVATION_PROPERTY))) {
                units.add(unitInfo);
            }
        }
        if (units.isEmpty()) {
            return;
        }

        final BeanNames beanNames = new BeanNames(beanManager, units);
        final ClassLoader loader = Thread.currentThread().getContextClassLoader();
        final Map<Set<Annotation>, String> unitsByQualifiers = new HashMap<>();
        for (final PersistenceUnitInfo unitInfo : units) {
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
                final String message = "Persistence units " + sameQualifiers + " and " + unitInfo.name + " have the same CDI qualifiers "
                        + qualifiers + ", injecting their beans with these qualifiers is ambiguous";
                if (unitInfo.qualifiers.isEmpty()) {
                    // several unqualified units is a common setup, which never injects these beans
                    LOGGER.info(message);
                } else {
                    LOGGER.warning(message);
                }
            }

            LOGGER.debug("Registering CDI beans for persistence unit " + unitInfo.name + " with qualifiers " + qualifiers);
            new UnitBeans(unitInfo, qualifiers, afterBeanDiscovery, beanManager).register(entityManagerScope, beanNames.claim(unitInfo));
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
        final WebBeansContext webBeansContext = OpenEJBLifecycle.CURRENT_WEB_BEANS_CONTEXT.get();
        if (webBeansContext == null) {
            return null;
        }

        if (!WebappWebBeansContext.class.isInstance(webBeansContext)) {
            return new ModuleScope(null, true);
        }

        // the container of a web module of an EAR
        final ContainerSystem containerSystem = SystemInstance.get().getComponent(ContainerSystem.class);
        if (containerSystem != null) {
            for (final AppContext appContext : containerSystem.getAppContexts()) {
                for (final WebContext webContext : appContext.getWebContexts()) {
                    if (webContext.getWebbeansContext() == webBeansContext) {
                        // no application-level container (no CDI enabled EJB module): nobody else
                        // registers the units outside the web modules, e.g. the ones of ear/lib jars
                        final boolean withApplicationUnits = WebappWebBeansContext.class.cast(webBeansContext).getParent() == null;
                        return new ModuleScope(webContext.getId(), withApplicationUnits);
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
     * container of a web module of an EAR, plus the units outside web modules when the EAR has no
     * application-level container.
     */
    private final class ModuleScope {
        private final String webappId;
        private final boolean withApplicationUnits;

        private ModuleScope(final String webappId, final boolean withApplicationUnits) {
            this.webappId = webappId;
            this.withApplicationUnits = withApplicationUnits;
        }

        private boolean isVisible(final AppInfo appInfo, final PersistenceUnitInfo unitInfo) {
            if (webappId == null) {
                return appInfo.webAppAlone || unitInfo.webappName == null;
            }
            return webappId.equals(unitInfo.webappName) || (withApplicationUnits && unitInfo.webappName == null);
        }
    }

    /**
     * Hands out the {@code EntityManagerFactory} bean names: the unit name, unless it would make the
     * deployment fail as a duplicate or {@code x.y}/{@code x} EL name.
     */
    private final class BeanNames {
        private final Set<String> taken = new HashSet<>();
        private final Set<String> sharedUnitNames = new HashSet<>();

        private BeanNames(final BeanManager beanManager, final List<PersistenceUnitInfo> units) {
            for (final Bean<?> bean : beanManager.getBeans(Object.class, Any.Literal.INSTANCE)) {
                if (bean.getName() != null) {
                    taken.add(bean.getName());
                }
            }

            final Set<String> unitNames = new HashSet<>();
            for (final PersistenceUnitInfo unitInfo : units) {
                if (!unitNames.add(unitInfo.name)) {
                    sharedUnitNames.add(unitInfo.name);
                }
            }
        }

        /**
         * @return the bean name of the unit's {@code EntityManagerFactory}, {@code null} for none
         */
        private String claim(final PersistenceUnitInfo unitInfo) {
            final String name = unitInfo.name;
            if (name == null || name.isEmpty()) {
                return null;
            }
            if (sharedUnitNames.contains(name)) {
                LOGGER.warning("Several persistence units are named " + name + ", their EntityManagerFactory CDI beans get no bean name");
                return null;
            }
            if (taken.contains(name) || clashesWithTaken(name)) {
                LOGGER.warning("The bean name " + name + " is already used, or clashes with the name of another bean, "
                        + "the EntityManagerFactory CDI bean of persistence unit " + name + " gets no bean name");
                return null;
            }
            taken.add(name);
            return name;
        }

        // x.y and x conflict (CDI 4.1, 2.6.2): checks both directions
        private boolean clashesWithTaken(final String name) {
            for (int dot = name.indexOf('.'); dot > 0; dot = name.indexOf('.', dot + 1)) {
                if (taken.contains(name.substring(0, dot))) {
                    return true;
                }
            }
            final String prefix = name + ".";
            for (final String other : taken) {
                if (other.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Registers the beans of one persistence unit. It lives only during {@code AfterBeanDiscovery}:
     * the bean callbacks capture a {@link UnitResources} or an {@link ApplicationFactory}, not this
     * object, so the event is not retained for the life of the container.
     */
    private final class UnitBeans {
        private final PersistenceUnitInfo unitInfo;
        private final Set<Annotation> qualifiers;
        private final Annotation[] beanQualifiers;
        private final AfterBeanDiscovery afterBeanDiscovery;
        private final BeanManager beanManager;
        private final UnitResources resources;
        private final boolean registerFactory;

        private UnitBeans(final PersistenceUnitInfo unitInfo, final Set<Annotation> qualifiers,
                          final AfterBeanDiscovery afterBeanDiscovery, final BeanManager beanManager) {
            this.unitInfo = unitInfo;
            this.qualifiers = qualifiers;
            this.afterBeanDiscovery = afterBeanDiscovery;
            this.beanManager = beanManager;
            this.resources = new UnitResources(unitInfo.id, unitInfo.name);
            this.registerFactory = isFree(EntityManagerFactory.class);

            final Set<Annotation> all = new LinkedHashSet<>(qualifiers);
            all.add(Any.Literal.INSTANCE);
            this.beanQualifiers = all.toArray(new Annotation[0]);
        }

        private void register(final Class<? extends Annotation> entityManagerScope, final String beanName) {
            final UnitResources unit = resources;
            if (registerFactory) {
                afterBeanDiscovery.addBean()
                        .id(id(EntityManagerFactory.class))
                        .beanClass(EntityManagerFactory.class)
                        .types(Object.class, EntityManagerFactory.class)
                        .qualifiers(beanQualifiers)
                        .scope(ApplicationScoped.class)
                        .name(beanName)
                        .createWith(creationalContext -> unit.entityManagerFactory());
            }

            if (isJta()) {
                if (isFree(EntityManager.class)) {
                    if (!registerFactory) {
                        LOGGER.info("The EntityManager CDI bean of persistence unit " + unitInfo.name + " is the unit's container-managed "
                                + "entity manager, whereas the CriteriaBuilder, PersistenceUnitUtil, Cache, SchemaManager and Metamodel "
                                + "beans it registers for the unit come from the EntityManagerFactory bean the application provides");
                    }
                    afterBeanDiscovery.addBean()
                            .id(id(EntityManager.class))
                            .beanClass(EntityManager.class)
                            .types(Object.class, EntityManager.class)
                            .qualifiers(beanQualifiers)
                            .scope(entityManagerScope)
                            .createWith(creationalContext -> unit.entityManager());
                }
            } else {
                LOGGER.info("Persistence unit " + unitInfo.name + " is a RESOURCE_LOCAL one, "
                        + "no container-managed EntityManager CDI bean is registered for it");
            }

            final ApplicationFactory applicationFactory = registerFactory ? null : new ApplicationFactory(beanManager, qualifiers, unitInfo.name);
            addFactoryAccessor(CriteriaBuilder.class, EntityManagerFactory::getCriteriaBuilder, applicationFactory);
            addFactoryAccessor(PersistenceUnitUtil.class, EntityManagerFactory::getPersistenceUnitUtil, applicationFactory);
            addFactoryAccessor(Cache.class, EntityManagerFactory::getCache, applicationFactory);
            addFactoryAccessor(SchemaManager.class, EntityManagerFactory::getSchemaManager, applicationFactory);
            addFactoryAccessor(Metamodel.class, EntityManagerFactory::getMetamodel, applicationFactory);
        }

        private <T> void addFactoryAccessor(final Class<T> type, final Function<EntityManagerFactory, T> getter,
                                            final ApplicationFactory applicationFactory) {
            if (!isFree(type)) {
                return;
            }
            final BeanConfigurator<Object> accessor = afterBeanDiscovery.addBean()
                    .id(id(type))
                    .beanClass(type)
                    .types(Object.class, type)
                    .qualifiers(beanQualifiers)
                    .scope(Dependent.class);
            if (applicationFactory == null) {
                // Keep the unit identity even when several units have the same qualifiers.
                final UnitResources unit = resources;
                accessor.createWith(context -> getter.apply(unit.entityManagerFactory()));
            } else {
                // the application's factory bean may be @Dependent: it lives as long as the utility object
                accessor.createWith(context -> applicationFactory.obtain(getter))
                        .destroyWith((instance, context) -> applicationFactory.release(instance));
            }
        }

        /**
         * Keeps a bean the application already provides with the same type and qualifiers,
         * {@code @Produces @PersistenceContext EntityManager em;} being the common case.
         */
        private boolean isFree(final Class<?> type) {
            for (final Bean<?> bean : beanManager.getBeans(type, qualifiers.toArray(new Annotation[0]))) {
                if (!isInheritedUnitBean(bean)) {
                    LOGGER.info("The application provides a " + type.getName() + " bean with qualifiers " + qualifiers
                            + ", not registering the one of persistence unit " + unitInfo.name);
                    return false;
                }
            }
            return true;
        }

        /**
         * The container of a web module of an EAR sees the beans of the application-level units: the
         * module's own unit is closer and wins, its beans hide the inherited ones once the container
         * started. The beans this extension registers in the container being started are not deployed
         * yet, so any of them found here comes from the application-level container.
         */
        private boolean isInheritedUnitBean(final Bean<?> bean) {
            if (!(bean instanceof PassivationCapable passivationCapable)) {
                return false;
            }
            final String id = passivationCapable.getId();
            return id != null && id.startsWith(BEAN_ID_PREFIX);
        }

        private boolean isJta() {
            return unitInfo.transactionType == null
                    || PersistenceUnitTransactionType.JTA.name().equals(unitInfo.transactionType);
        }

        private String id(final Class<?> type) {
            return BEAN_ID_PREFIX + type.getName() + "#" + unitInfo.id;
        }
    }

    /**
     * The {@code EntityManagerFactory} bean the application provides for the qualifiers of a unit, as
     * the utility beans use it. A {@code @Dependent} factory instance is obtained for each utility
     * object and destroyed with it, so the application's disposer runs; a factory of any other scope
     * (normal or pseudo-scoped such as {@code @Singleton}) belongs to its context and is never destroyed here.
     * It keeps the {@link BeanManager} of the deployment for the life of the container, as the
     * utility beans need it each time they are created.
     */
    private final class ApplicationFactory {
        private final BeanManager beanManager;
        private final Annotation[] qualifiers;
        private final String unitName;
        private final Map<Object, Deque<Runnable>> destroyers = new IdentityHashMap<>();
        private volatile Bean<?> bean;

        private ApplicationFactory(final BeanManager beanManager, final Set<Annotation> qualifiers, final String unitName) {
            this.beanManager = beanManager;
            this.qualifiers = qualifiers.toArray(new Annotation[0]);
            this.unitName = unitName;
        }

        private <T> T obtain(final Function<EntityManagerFactory, T> getter) {
            final Bean<?> factoryBean = bean();
            final CreationalContext<?> creationalContext = beanManager.createCreationalContext(factoryBean);
            final Object factory = beanManager.getReference(factoryBean, EntityManagerFactory.class, creationalContext);
            if (factoryBean.getScope() != Dependent.class) {
                // a client proxy or a pseudo-scoped (e.g. @Singleton) instance: the factory lives in its own context
                return getter.apply(EntityManagerFactory.class.cast(factory));
            }

            final Runnable destroyer = () -> destroy(factoryBean, factory, creationalContext);
            final T instance;
            try {
                instance = getter.apply(EntityManagerFactory.class.cast(factory));
            } catch (final RuntimeException | Error e) {
                destroyer.run();
                throw e;
            }
            if (instance == null) { // CDI does not destroy a null instance
                destroyer.run();
                return null;
            }
            synchronized (destroyers) {
                destroyers.computeIfAbsent(instance, key -> new ArrayDeque<>()).push(destroyer);
            }
            return instance;
        }

        /**
         * Destroys the {@code @Dependent} factory obtained for a utility object being destroyed.
         */
        private void release(final Object instance) {
            final Runnable destroyer;
            synchronized (destroyers) {
                final Deque<Runnable> instanceDestroyers = destroyers.get(instance);
                if (instanceDestroyers == null) {
                    return;
                }
                destroyer = instanceDestroyers.pop();
                if (instanceDestroyers.isEmpty()) {
                    destroyers.remove(instance);
                }
            }
            destroyer.run();
        }

        @SuppressWarnings("unchecked")
        private <F> void destroy(final Bean<F> factoryBean, final Object factory, final CreationalContext<?> creationalContext) {
            // Bean.destroy runs the disposer and releases the factory's own dependent objects
            factoryBean.destroy((F) factory, (CreationalContext<F>) creationalContext);
        }

        private Bean<?> bean() {
            Bean<?> resolved = bean;
            if (resolved == null) {
                resolved = beanManager.resolve(beanManager.getBeans(EntityManagerFactory.class, qualifiers));
                if (resolved == null) {
                    throw new IllegalStateException("No EntityManagerFactory bean for the qualifiers of persistence unit " + unitName);
                }
                bean = resolved;
            }
            return resolved;
        }
    }

    /**
     * What the beans of a unit need at runtime: the unit's id and name only.
     */
    private final class UnitResources {
        private final String unitId;
        private final String unitName;

        private UnitResources(final String unitId, final String unitName) {
            this.unitId = unitId;
            this.unitName = unitName;
        }

        private EntityManager entityManager() {
            final JtaEntityManagerRegistry registry = SystemInstance.get().getComponent(JtaEntityManagerRegistry.class);
            if (registry == null) {
                throw new IllegalStateException("No JtaEntityManagerRegistry available for persistence unit " + unitName);
            }
            return new JtaEntityManager(unitName, registry, entityManagerFactory(), null, false, null);
        }

        /**
         * The {@code ReloadableEntityManagerFactory} bound for the unit: the very instance
         * {@code @PersistenceContext}/{@code @PersistenceUnit} use, so the
         * {@link JtaEntityManagerRegistry} shares one persistence context per transaction.
         */
        private EntityManagerFactory entityManagerFactory() {
            final ContainerSystem containerSystem = SystemInstance.get().getComponent(ContainerSystem.class);
            if (containerSystem == null) {
                throw new IllegalStateException("ContainerSystem is not available");
            }

            final Object instance;
            try {
                instance = containerSystem.getJNDIContext().lookup(JndiConstants.PERSISTENCE_UNIT_NAMING_CONTEXT + unitId);
            } catch (final NamingException e) {
                throw new IllegalStateException("Unable to find the EntityManagerFactory of persistence unit " + unitName, e);
            }
            if (!EntityManagerFactory.class.isInstance(instance)) {
                throw new IllegalStateException("Persistence unit " + unitName + " is bound to "
                        + (instance == null ? "null" : instance.getClass().getName()) + ", not an EntityManagerFactory");
            }
            return EntityManagerFactory.class.cast(instance);
        }
    }
}
