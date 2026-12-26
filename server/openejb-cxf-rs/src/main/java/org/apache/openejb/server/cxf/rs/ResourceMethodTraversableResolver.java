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
package org.apache.openejb.server.cxf.rs;

import jakarta.validation.Path;
import jakarta.validation.TraversableResolver;
import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import org.apache.cxf.jaxrs.utils.AnnotationUtils;

import java.beans.Introspector;
import java.lang.annotation.ElementType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Keeps resource methods and sub-resource locators that look like getters, such as
 * {@code @GET @Valid List<Item> getItems()}, out of the validation of a resource instance.
 * Bean Validation would otherwise read them as properties and so invoke them before the request
 * is dispatched to them (Jakarta REST 4.0 section 7.4). Their return value is validated as such
 * once they have been invoked, fields and other properties of the resource are still validated.
 *
 * <p>A resource method whose validation on execution {@link ValidateOnExecution} turns off stays a property of the
 * resource. The annotation does not apply to the validation of an object, and the same section requires such a method
 * to be validated before the invocation regardless of it.
 */
public class ResourceMethodTraversableResolver implements TraversableResolver {
    private final TraversableResolver delegate;
    private final ConcurrentMap<Class<?>, Set<String>> resourceMethodProperties = new ConcurrentHashMap<>();

    public ResourceMethodTraversableResolver(final TraversableResolver delegate) {
        this.delegate = delegate;
    }

    @Override
    public boolean isReachable(final Object traversableObject, final Path.Node traversableProperty,
                               final Class<?> rootBeanType, final Path pathToTraversableObject,
                               final ElementType elementType) {
        if (elementType == ElementType.METHOD && traversableObject != null && traversableProperty != null
                && isResourceMethod(traversableObject.getClass(), traversableProperty.getName())) {
            return false;
        }
        return delegate.isReachable(traversableObject, traversableProperty, rootBeanType, pathToTraversableObject, elementType);
    }

    @Override
    public boolean isCascadable(final Object traversableObject, final Path.Node traversableProperty,
                                final Class<?> rootBeanType, final Path pathToTraversableObject,
                                final ElementType elementType) {
        return delegate.isCascadable(traversableObject, traversableProperty, rootBeanType, pathToTraversableObject, elementType);
    }

    private boolean isResourceMethod(final Class<?> type, final String property) {
        return property != null && resourceMethodProperties.computeIfAbsent(type, this::findResourceMethodProperties).contains(property);
    }

    private Set<String> findResourceMethodProperties(final Class<?> type) {
        final Set<String> properties = new HashSet<>();
        for (final Method method : type.getMethods()) { // resource methods are public
            final String suffix = getterSuffix(method);
            if (suffix == null) {
                continue;
            }
            final Method annotated = AnnotationUtils.getAnnotatedMethod(type, method);
            if ((AnnotationUtils.getHttpMethodValue(annotated) != null
                    || AnnotationUtils.getMethodAnnotation(annotated, jakarta.ws.rs.Path.class) != null)
                    && !isGetterValidationDisabled(annotated)) {
                // Bean Validation providers differ on the case of names such as getURL()
                properties.add(Introspector.decapitalize(suffix));
                properties.add(suffix.substring(0, 1).toLowerCase(Locale.ROOT) + suffix.substring(1));
            }
        }
        return properties;
    }

    /**
     * The annotation of the method takes precedence over the one of its declaring type, where {@code IMPLICIT} is
     * equivalent to no annotation (Jakarta Validation 3.1 section 11.1.2).
     */
    private boolean isGetterValidationDisabled(final Method getter) {
        ValidateOnExecution validateOnExecution = getter.getAnnotation(ValidateOnExecution.class);
        if (validateOnExecution == null) {
            validateOnExecution = getter.getDeclaringClass().getAnnotation(ValidateOnExecution.class);
        }
        if (validateOnExecution == null) {
            return false;
        }
        final List<ExecutableType> types = Arrays.asList(validateOnExecution.type());
        return !types.contains(ExecutableType.IMPLICIT) && !types.contains(ExecutableType.ALL)
                && !types.contains(ExecutableType.GETTER_METHODS);
    }

    private String getterSuffix(final Method method) {
        if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 0) {
            return null;
        }
        final String name = method.getName();
        if (name.length() > 2 && name.startsWith("is") && method.getReturnType() == boolean.class) {
            return name.substring(2);
        }
        if (name.length() > 3 && name.startsWith("get") && method.getReturnType() != void.class) {
            return name.substring(3);
        }
        return null;
    }
}
