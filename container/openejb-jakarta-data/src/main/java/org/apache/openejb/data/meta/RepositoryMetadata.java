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
package org.apache.openejb.data.meta;

import jakarta.data.repository.By;
import jakarta.data.repository.Delete;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.data.repository.Update;
import jakarta.persistence.Entity;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class RepositoryMetadata {

    private final Class<?> repositoryInterface;
    private final Class<?> entityClass;
    private final String dataStore;
    private final Map<Method, Class<?>> entityClassByMethod = new ConcurrentHashMap<>();

    public RepositoryMetadata(final Class<?> repositoryInterface) {
        this.repositoryInterface = repositoryInterface;

        final Repository repoAnnotation = repositoryInterface.getAnnotation(Repository.class);
        this.dataStore = repoAnnotation != null ? repoAnnotation.dataStore() : "";

        this.entityClass = resolveEntityClass(repositoryInterface);
    }

    /**
     * Resolves the primary entity type of a repository: the first type argument of a {@code DataRepository}
     * supertype or, for a repository without one, the JPA entity type all of its lifecycle methods share.
     *
     * @return the primary entity type, or {@code Object.class} if the repository has none
     */
    public static Class<?> resolveEntityClass(final Class<?> repoInterface) {
        final Class<?> declared = resolveDeclaredEntityClass(repoInterface);
        if (declared != Object.class) {
            return declared;
        }
        return resolveLifecycleEntityClass(repoInterface);
    }

    /**
     * The entity type a repository declares through the first type argument of a {@code DataRepository}
     * supertype, such as {@code CrudRepository<Person, Long>}.
     *
     * @return the declared entity type, or {@code Object.class} if the repository has no such supertype
     */
    public static Class<?> resolveDeclaredEntityClass(final Class<?> repoInterface) {
        for (final Type type : repoInterface.getGenericInterfaces()) {
            if (type instanceof ParameterizedType pt) {
                final Type rawType = pt.getRawType();
                if (rawType instanceof Class<?> rawClass && isDataRepository(rawClass)) {
                    final Type[] args = pt.getActualTypeArguments();
                    if (args.length >= 1 && args[0] instanceof Class<?>) {
                        return (Class<?>) args[0];
                    }
                }
                // recurse into parent interfaces
                if (rawType instanceof Class<?> rawClass) {
                    final Class<?> result = resolveDeclaredEntityClass(rawClass);
                    if (result != Object.class) {
                        return result;
                    }
                }
            } else if (type instanceof Class<?> parentInterface) {
                final Class<?> result = resolveDeclaredEntityClass(parentInterface);
                if (result != Object.class) {
                    return result;
                }
            }
        }
        return Object.class;
    }

    /**
     * The entity type shared by all lifecycle methods ({@code @Insert}, {@code @Update}, {@code @Save}
     * and {@code @Delete} with an entity parameter) of a repository, or {@code Object.class} if the
     * repository has no lifecycle method or its lifecycle methods operate on different entity types.
     * Only types annotated with {@link Entity} count: the single parameter of a {@code @Delete} or
     * {@code @Update} method can also be an attribute value, such as an embeddable, that must not
     * become the primary entity type of the repository.
     */
    private static Class<?> resolveLifecycleEntityClass(final Class<?> repoInterface) {
        final Set<Class<?>> entityClasses = new LinkedHashSet<>();
        for (final Method method : repoInterface.getMethods()) {
            if (method.isDefault() || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            final Class<?> entityClass = lifecycleEntityClass(method);
            if (entityClass != null && entityClass.isAnnotationPresent(Entity.class)) {
                entityClasses.add(entityClass);
            }
        }
        return entityClasses.size() == 1 ? entityClasses.iterator().next() : Object.class;
    }

    /**
     * The entity type a lifecycle method operates on: its single parameter, or the element type of
     * that parameter if it is an array or an {@code Iterable}.
     *
     * @return the entity type, or {@code null} if the method is not a lifecycle method
     */
    static Class<?> lifecycleEntityClass(final Method method) {
        if (!method.isAnnotationPresent(Insert.class) && !method.isAnnotationPresent(Update.class)
            && !method.isAnnotationPresent(Save.class) && !method.isAnnotationPresent(Delete.class)) {
            return null;
        }
        if (method.getParameterCount() != 1 || method.getParameters()[0].isAnnotationPresent(By.class)) {
            return null;
        }
        return candidateEntity(elementType(method.getGenericParameterTypes()[0]));
    }

    /**
     * The entity type a method returns: the return type, the component type of an array or the type
     * argument of a generic type such as {@code Optional}, {@code List}, {@code Page} or {@code Stream}.
     *
     * @return the entity type, or {@code null} if the method does not return entities
     */
    static Class<?> resultEntityClass(final Method method) {
        return candidateEntity(elementType(method.getGenericReturnType()));
    }

    private static Class<?> elementType(final Type type) {
        if (type instanceof Class<?> clazz) {
            return clazz.isArray() ? clazz.getComponentType() : clazz;
        }
        if (type instanceof GenericArrayType arrayType) {
            return elementType(arrayType.getGenericComponentType());
        }
        if (type instanceof ParameterizedType parameterized) {
            final Type[] arguments = parameterized.getActualTypeArguments();
            if (arguments.length == 1 && arguments[0] instanceof Class<?> argument) {
                return argument;
            }
        }
        return null;
    }

    /**
     * Rejects types that cannot be entities: primitives, arrays, enums and the types of the JDK
     * and of the Jakarta Data API.
     */
    private static Class<?> candidateEntity(final Class<?> type) {
        if (type == null || type.isPrimitive() || type.isArray() || type.isEnum() || type.isInterface()) {
            return null;
        }
        final String name = type.getName();
        if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jakarta.")) {
            return null;
        }
        return type;
    }

    private static boolean isDataRepository(final Class<?> clazz) {
        if (clazz.getName().startsWith("jakarta.data.repository.")) {
            return true;
        }
        for (final Class<?> iface : clazz.getInterfaces()) {
            if (isDataRepository(iface)) {
                return true;
            }
        }
        return false;
    }

    public Class<?> getRepositoryInterface() {
        return repositoryInterface;
    }

    public Class<?> getEntityClass() {
        return entityClass;
    }

    /**
     * The entity type a repository method operates on. This is the primary entity type of the repository
     * if it has one. Otherwise it is the entity type of the method itself: the entity parameter of a
     * lifecycle method, or the entity type the method returns.
     *
     * @return the entity type, or {@code Object.class} if none can be determined
     */
    public Class<?> getEntityClass(final Method method) {
        if (entityClass != Object.class) {
            return entityClass;
        }
        return entityClassByMethod.computeIfAbsent(method, m -> {
            final Class<?> fromParameter = lifecycleEntityClass(m);
            if (fromParameter != null) {
                return fromParameter;
            }
            final Class<?> fromResult = resultEntityClass(m);
            return fromResult != null ? fromResult : Object.class;
        });
    }

    public String getDataStore() {
        return dataStore;
    }
}
