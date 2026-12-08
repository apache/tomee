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
package org.apache.openejb.cdi;

import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.util.Nonbinding;
import jakarta.inject.Qualifier;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Turns qualifier class names taken from configuration (deployment descriptors,
 * resource properties, {@code persistence.xml}) into qualifier instances usable for
 * synthetic beans registered in {@link AfterBeanDiscovery}.
 *
 * <p>A qualifier is only accepted when it is a loadable annotation type annotated with
 * {@code @Qualifier} whose members all have a default value and are {@code @Nonbinding}:
 * the instance created for it can only carry the default member values, so a binding
 * member could never be matched reliably. The instances honour the
 * {@link Annotation#equals(Object)} and {@link Annotation#hashCode()} contracts.
 */
public class QualifierFactory {

    /**
     * Validates the qualifier class names and creates one instance per qualifier type.
     *
     * @param qualifierNames     fully qualified names of the qualifier annotation types
     * @param owner              description of what the qualifiers are declared for, used in error messages
     * @param loader             class loader used to load the qualifier types
     * @param afterBeanDiscovery event used to report definition errors
     * @return the qualifier instances, in declaration order, or {@code null} if a qualifier
     * is invalid, in which case a definition error has been reported
     */
    public Set<Annotation> createQualifiers(final Collection<String> qualifierNames,
                                            final String owner,
                                            final ClassLoader loader,
                                            final AfterBeanDiscovery afterBeanDiscovery) {
        final Set<Annotation> qualifiers = new LinkedHashSet<>();
        for (final String qualifierName : qualifierNames) {
            final Class<?> qualifierClass;
            try {
                qualifierClass = loader.loadClass(qualifierName);
            } catch (final ClassNotFoundException | LinkageError e) {
                afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Qualifier class " + qualifierName
                        + " for " + owner + " cannot be loaded", e));
                return null;
            }

            if (!qualifierClass.isAnnotation()) {
                afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Qualifier " + qualifierName
                        + " for " + owner + " must be an annotation type"));
                return null;
            }

            @SuppressWarnings("unchecked")
            final Class<? extends Annotation> annotationClass = (Class<? extends Annotation>) qualifierClass;
            if (!annotationClass.isAnnotationPresent(Qualifier.class)) {
                afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Qualifier " + qualifierName
                        + " for " + owner + " must be annotated with @Qualifier"));
                return null;
            }

            for (final Method member : annotationClass.getDeclaredMethods()) {
                if (member.getDefaultValue() == null) {
                    afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Qualifier " + qualifierName
                            + " for " + owner + " must not declare members without defaults"));
                    return null;
                }
                if (!member.isAnnotationPresent(Nonbinding.class)) {
                    afterBeanDiscovery.addDefinitionError(new IllegalArgumentException("Qualifier " + qualifierName
                            + " for " + owner + " must use @Nonbinding on member " + member.getName()));
                    return null;
                }
            }

            qualifiers.add(createQualifierAnnotation(annotationClass));
        }
        return qualifiers;
    }

    /**
     * Creates an instance of the given annotation type whose members answer their default value.
     */
    public Annotation createQualifierAnnotation(final Class<? extends Annotation> qualifierType) {
        final Map<String, Object> values = new LinkedHashMap<>();
        for (final Method method : qualifierType.getDeclaredMethods()) {
            values.put(method.getName(), method.getDefaultValue());
        }

        final InvocationHandler handler = (final Object proxy, final Method method, final Object[] args) -> {
            final String name = method.getName();
            if ("annotationType".equals(name) && method.getParameterCount() == 0) {
                return qualifierType;
            }
            if ("equals".equals(name) && method.getParameterCount() == 1) {
                return annotationEquals(qualifierType, values, args[0]);
            }
            if ("hashCode".equals(name) && method.getParameterCount() == 0) {
                return annotationHashCode(values);
            }
            if ("toString".equals(name) && method.getParameterCount() == 0) {
                return annotationToString(qualifierType, values);
            }
            if (values.containsKey(name)) {
                return values.get(name);
            }
            throw new IllegalStateException("Unsupported annotation method: " + method);
        };

        return Annotation.class.cast(Proxy.newProxyInstance(
                qualifierType.getClassLoader(),
                new Class<?>[] { qualifierType },
                handler));
    }

    private boolean annotationEquals(final Class<? extends Annotation> qualifierType,
                                     final Map<String, Object> values,
                                     final Object other) {
        if (other == null || !qualifierType.isInstance(other)) {
            return false;
        }
        for (final Map.Entry<String, Object> entry : values.entrySet()) {
            try {
                final Method method = qualifierType.getMethod(entry.getKey());
                if (!memberValueEquals(entry.getValue(), method.invoke(other))) {
                    return false;
                }
            } catch (final Exception e) {
                return false;
            }
        }
        return true;
    }

    private int annotationHashCode(final Map<String, Object> values) {
        int hash = 0;
        for (final Map.Entry<String, Object> entry : values.entrySet()) {
            hash += (127 * entry.getKey().hashCode()) ^ memberValueHashCode(entry.getValue());
        }
        return hash;
    }

    private String annotationToString(final Class<? extends Annotation> qualifierType,
                                      final Map<String, Object> values) {
        final StringBuilder builder = new StringBuilder("@").append(qualifierType.getName()).append("(");
        boolean first = true;
        for (final Map.Entry<String, Object> entry : values.entrySet()) {
            if (!first) {
                builder.append(", ");
            }
            builder.append(entry.getKey()).append("=").append(entry.getValue());
            first = false;
        }
        return builder.append(")").toString();
    }

    private int memberValueHashCode(final Object value) {
        final Class<?> valueType = value.getClass();
        if (!valueType.isArray()) {
            return value.hashCode();
        }
        if (valueType == byte[].class) {
            return Arrays.hashCode((byte[]) value);
        }
        if (valueType == short[].class) {
            return Arrays.hashCode((short[]) value);
        }
        if (valueType == int[].class) {
            return Arrays.hashCode((int[]) value);
        }
        if (valueType == long[].class) {
            return Arrays.hashCode((long[]) value);
        }
        if (valueType == char[].class) {
            return Arrays.hashCode((char[]) value);
        }
        if (valueType == float[].class) {
            return Arrays.hashCode((float[]) value);
        }
        if (valueType == double[].class) {
            return Arrays.hashCode((double[]) value);
        }
        if (valueType == boolean[].class) {
            return Arrays.hashCode((boolean[]) value);
        }
        return Arrays.hashCode((Object[]) value);
    }

    private boolean memberValueEquals(final Object left, final Object right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        final Class<?> valueType = left.getClass();
        if (!valueType.isArray()) {
            return left.equals(right);
        }
        if (valueType == byte[].class) {
            return Arrays.equals((byte[]) left, (byte[]) right);
        }
        if (valueType == short[].class) {
            return Arrays.equals((short[]) left, (short[]) right);
        }
        if (valueType == int[].class) {
            return Arrays.equals((int[]) left, (int[]) right);
        }
        if (valueType == long[].class) {
            return Arrays.equals((long[]) left, (long[]) right);
        }
        if (valueType == char[].class) {
            return Arrays.equals((char[]) left, (char[]) right);
        }
        if (valueType == float[].class) {
            return Arrays.equals((float[]) left, (float[]) right);
        }
        if (valueType == double[].class) {
            return Arrays.equals((double[]) left, (double[]) right);
        }
        if (valueType == boolean[].class) {
            return Arrays.equals((boolean[]) left, (boolean[]) right);
        }
        return Arrays.equals((Object[]) left, (Object[]) right);
    }
}
