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
package org.apache.openejb.data.query;

import jakarta.data.exceptions.EmptyResultException;
import jakarta.data.exceptions.MappingException;
import jakarta.data.exceptions.NonUniqueResultException;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Converts query result lists into the single-result, {@link Optional} and array
 * return types of repository methods, as required by the Jakarta Data specification.
 */
public final class ResultAdapter {

    private static final Map<Class<?>, Class<?>> WRAPPERS = Map.of(
        boolean.class, Boolean.class, byte.class, Byte.class, short.class, Short.class, char.class, Character.class,
        int.class, Integer.class, long.class, Long.class, float.class, Float.class, double.class, Double.class);

    private ResultAdapter() {
    }

    /**
     * Returns the only element of the results for a method whose return type is a single
     * entity or value.
     *
     * @throws EmptyResultException     if there is no result
     * @throws NonUniqueResultException if there is more than one result
     */
    public static Object singleResult(final List<?> results, final Method method) {
        if (results.isEmpty()) {
            throw new EmptyResultException("No result found for repository method " + describe(method));
        }
        return uniqueResult(results, method);
    }

    /**
     * Returns the only element of the results wrapped in an {@link Optional}, or
     * {@link Optional#empty()} if there is no result.
     *
     * @throws NonUniqueResultException if there is more than one result
     */
    public static Optional<Object> optionalResult(final List<?> results, final Method method) {
        if (results.isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(uniqueResult(results, method));
    }

    /**
     * Copies the results into a new array of the given component type, which can be a
     * primitive type. A numeric result is converted to a numeric component type when no
     * information is lost, for example the {@code Long} values of a {@code COUNT} into an
     * {@code int[]}.
     *
     * @throws MappingException if a result cannot be stored in the array, such as a value
     *                          of another type, a number out of the range of the component
     *                          type or {@code null} for a primitive component type
     */
    public static Object toArray(final List<?> results, final Class<?> componentType) {
        final Object array = Array.newInstance(componentType, results.size());
        for (int i = 0; i < results.size(); i++) {
            Array.set(array, i, convert(results.get(i), componentType));
        }
        return array;
    }

    private static Object convert(final Object value, final Class<?> componentType) {
        final Class<?> type = componentType.isPrimitive() ? WRAPPERS.get(componentType) : componentType;
        if (value == null) {
            if (componentType.isPrimitive()) {
                throw new MappingException("Cannot store a null result in an array of " + componentType.getName());
            }
            return null;
        }
        if (type.isInstance(value)) {
            return value;
        }
        if (value instanceof Number number) {
            final Object converted = convertNumber(number, type);
            if (converted != null) {
                return converted;
            }
        }
        throw new MappingException("Cannot store the result " + value + " of type " + value.getClass().getName()
            + " in an array of " + componentType.getName());
    }

    /**
     * Converts a number to the given numeric type, or returns {@code null} if the type is not
     * numeric or the value does not fit into it.
     */
    private static Object convertNumber(final Number number, final Class<?> type) {
        final BigDecimal decimal;
        try {
            decimal = number instanceof BigDecimal big ? big
                : number instanceof BigInteger big ? new BigDecimal(big)
                : number instanceof Double || number instanceof Float ? new BigDecimal(number.toString())
                : BigDecimal.valueOf(number.longValue());
        } catch (final NumberFormatException e) {
            return null; // NaN or infinity
        }
        try {
            if (type == Long.class) {
                return decimal.longValueExact();
            }
            if (type == Integer.class) {
                return decimal.intValueExact();
            }
            if (type == Short.class) {
                return decimal.shortValueExact();
            }
            if (type == Byte.class) {
                return decimal.byteValueExact();
            }
            if (type == BigInteger.class) {
                return decimal.toBigIntegerExact();
            }
        } catch (final ArithmeticException e) {
            return null;
        }
        if (type == Double.class) {
            return number.doubleValue();
        }
        if (type == Float.class) {
            return number.floatValue();
        }
        if (type == BigDecimal.class) {
            return decimal;
        }
        return null;
    }

    private static Object uniqueResult(final List<?> results, final Method method) {
        if (results.size() > 1) {
            throw new NonUniqueResultException("Found " + results.size()
                + " results where at most one was expected for repository method " + describe(method));
        }
        return results.get(0);
    }

    private static String describe(final Method method) {
        return method.getDeclaringClass().getName() + "." + method.getName();
    }
}
