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

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * MicroProfile JWT lets a resource method carry constraints that validate the {@code JsonWebToken} of the caller
 * instead of the return value. Bean Validation cannot build the metadata of such a class, its validators do not
 * accept the return type, so MP-JWT validates these constraints, and the return value constraints next to them,
 * with classes it generates. The classification is the one of MP-JWT's {@code ClassValidationData}.
 */
final class MicroProfileJwtConstraints {

    private static final String JSON_WEB_TOKEN = "org.eclipse.microprofile.jwt.JsonWebToken";

    private static final ClassValue<Boolean> PRESENT = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            return hasJwtConstraints(type);
        }
    };

    private MicroProfileJwtConstraints() {
        // no-op
    }

    /**
     * @return {@code true} when a public method of the class has a constraint validating the {@code JsonWebToken}
     */
    static boolean isPresent(final Class<?> clazz) {
        return clazz != null && PRESENT.get(clazz);
    }

    private static boolean hasJwtConstraints(final Class<?> clazz) {
        final Class<?> jsonWebToken;
        try {
            jsonWebToken = Class.forName(JSON_WEB_TOKEN, false, clazz.getClassLoader());
        } catch (final ClassNotFoundException | LinkageError e) {
            return false; // MP-JWT is not available
        }

        for (final Method method : clazz.getMethods()) {
            if (method.getReturnType().isAssignableFrom(jsonWebToken)) {
                continue; // the constraints of a method returning the token apply to its return value
            }
            for (final Annotation annotation : method.getAnnotations()) {
                final Constraint constraint = annotation.annotationType().getAnnotation(Constraint.class);
                if (constraint == null) {
                    continue;
                }
                for (final Class<?> validator : constraint.validatedBy()) {
                    final Class<?> validatedType = validatedType(validator);
                    if (validatedType != null && validatedType.isAssignableFrom(jsonWebToken)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Class<?> validatedType(final Class<?> validator) {
        for (Class<?> c = validator; c != null && c != Object.class; c = c.getSuperclass()) {
            for (final Type type : c.getGenericInterfaces()) {
                if (type instanceof ParameterizedType parameterized && parameterized.getRawType() == ConstraintValidator.class) {
                    final Type validated = parameterized.getActualTypeArguments()[1];
                    if (validated instanceof Class<?> validatedClass) {
                        return validatedClass;
                    }
                    if (validated instanceof ParameterizedType validatedParameterized && validatedParameterized.getRawType() instanceof Class<?> raw) {
                        return raw;
                    }
                    return null;
                }
            }
        }
        return null;
    }
}
