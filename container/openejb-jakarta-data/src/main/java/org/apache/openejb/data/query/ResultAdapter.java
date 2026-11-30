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
import jakarta.data.exceptions.NonUniqueResultException;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

/**
 * Converts query result lists into the single-result, {@link Optional} and array
 * return types of repository methods, as required by the Jakarta Data specification.
 */
public final class ResultAdapter {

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
     * primitive type.
     */
    public static Object toArray(final List<?> results, final Class<?> componentType) {
        final Object array = Array.newInstance(componentType, results.size());
        for (int i = 0; i < results.size(); i++) {
            Array.set(array, i, results.get(i));
        }
        return array;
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
