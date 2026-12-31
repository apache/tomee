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

import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import org.apache.webbeans.util.GenericsUtil;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Automatic method validation for CDI beans (Jakarta Validation 3.1, section 11.1.2). */
final class ExecutableValidationPolicy {
    private final boolean enabled;
    private final Set<ExecutableType> defaults;
    private final ConcurrentMap<Method, Decision> decisions = new ConcurrentHashMap<>();

    private enum Decision {
        AUTOMATIC, REST_ONLY, DISABLED
    }

    ExecutableValidationPolicy(final boolean enabled, final Set<ExecutableType> defaults) {
        this.enabled = enabled;
        this.defaults = Set.copyOf(defaults);
    }

    boolean isValidated(final Method method) {
        return decisions.computeIfAbsent(method, this::resolve) == Decision.AUTOMATIC;
    }

    boolean isDisabled(final Method method) {
        return decisions.computeIfAbsent(method, this::resolve) == Decision.DISABLED;
    }

    private Decision resolve(final Method method) {
        if (!enabled || Modifier.isStatic(method.getModifiers())) {
            return Decision.DISABLED;
        }
        final ValidateOnExecution annotation = annotation(method);
        if (annotation != null) {
            return includes(annotation, method) ? Decision.AUTOMATIC : Decision.DISABLED;
        }
        final ExecutableType type = type(method);
        if (defaults.contains(type) || defaults.contains(ExecutableType.ALL)) {
            return Decision.AUTOMATIC;
        }
        // A getter omitted from the CDI defaults still needs return value validation by CXF.
        return type == ExecutableType.GETTER_METHODS ? Decision.REST_ONLY : Decision.DISABLED;
    }

    private static boolean includes(final ValidateOnExecution annotation, final Method method) {
        final var types = Arrays.asList(annotation.type());
        return types.contains(ExecutableType.ALL) || types.contains(ExecutableType.IMPLICIT) || types.contains(type(method));
    }

    private static ExecutableType type(final Method method) {
        return getterSuffix(method) == null ? ExecutableType.NON_GETTER_METHODS : ExecutableType.GETTER_METHODS;
    }

    private static ValidateOnExecution annotation(final Method method) {
        final Method declaration = declaration(method.getDeclaringClass(), method);
        final ValidateOnExecution annotation = declaration.getAnnotation(ValidateOnExecution.class);
        if (annotation != null) {
            return annotation;
        }
        final ValidateOnExecution onType = declaration.getDeclaringClass().getAnnotation(ValidateOnExecution.class);
        return onType != null && Arrays.asList(onType.type()).contains(ExecutableType.IMPLICIT) ? null : onType;
    }

    // An override inherits the validation rules of the original declaration, including interface methods.
    private static Method declaration(final Class<?> type, final Method method) {
        if (type.getSuperclass() != null) {
            final Method inherited = declaration(type.getSuperclass(), method);
            if (inherited != null) {
                return inherited;
            }
        }
        for (final Class<?> contract : type.getInterfaces()) {
            final Method inherited = declaration(contract, method);
            if (inherited != null) {
                return inherited;
            }
        }
        if (type == method.getDeclaringClass()) {
            return method;
        }
        for (final Method candidate : type.getDeclaredMethods()) {
            final int modifiers = candidate.getModifiers();
            if (!candidate.getName().equals(method.getName()) || candidate.getParameterCount() != method.getParameterCount()
                    || Modifier.isPrivate(modifiers) || Modifier.isStatic(modifiers) || candidate.isBridge()) {
                continue;
            }
            if (!Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers)
                    && !type.getPackageName().equals(method.getDeclaringClass().getPackageName())) {
                continue;
            }
            if (Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes())
                    || Arrays.equals(GenericsUtil.resolveParameterTypes(method.getDeclaringClass(), candidate), method.getGenericParameterTypes())) {
                return candidate;
            }
        }
        return null;
    }

    static String getterSuffix(final Method method) {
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
