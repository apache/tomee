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
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultAdapterTest {

    private static Method method() throws NoSuchMethodException {
        return ResultAdapterTest.class.getDeclaredMethod("method");
    }

    @Test
    void singleResultReturnsTheOnlyElement() throws Exception {
        assertEquals("a", ResultAdapter.singleResult(List.of("a"), method()));
    }

    @Test
    void singleResultThrowsEmptyResultException() throws Exception {
        final Method method = method();
        assertThrows(EmptyResultException.class, () -> ResultAdapter.singleResult(List.of(), method));
    }

    @Test
    void singleResultThrowsNonUniqueResultException() throws Exception {
        final Method method = method();
        assertThrows(NonUniqueResultException.class, () -> ResultAdapter.singleResult(List.of("a", "b"), method));
    }

    @Test
    void optionalResultIsEmptyWithoutResult() throws Exception {
        assertEquals(Optional.empty(), ResultAdapter.optionalResult(List.of(), method()));
    }

    @Test
    void optionalResultWrapsTheOnlyElement() throws Exception {
        assertEquals(Optional.of("a"), ResultAdapter.optionalResult(List.of("a"), method()));
    }

    @Test
    void optionalResultThrowsNonUniqueResultException() throws Exception {
        final Method method = method();
        assertThrows(NonUniqueResultException.class, () -> ResultAdapter.optionalResult(List.of("a", "b"), method));
    }

    @Test
    void toArrayUsesTheComponentType() {
        final Object array = ResultAdapter.toArray(List.of(1L, 2L), Long.class);
        assertTrue(array instanceof Long[]);
        assertArrayEquals(new Long[]{1L, 2L}, (Long[]) array);
    }

    @Test
    void toArrayUnboxesIntoPrimitiveArrays() {
        final Object array = ResultAdapter.toArray(List.of(3, 4), int.class);
        assertTrue(array instanceof int[]);
        assertArrayEquals(new int[]{3, 4}, (int[]) array);
    }

    @Test
    void toArrayOfNoResultsIsEmpty() {
        final Object array = ResultAdapter.toArray(List.of(), Character.class);
        assertTrue(array instanceof Character[]);
        assertEquals(0, ((Character[]) array).length);
    }

    @Test
    void toArrayRejectsIncompatibleElements() {
        assertThrows(IllegalArgumentException.class, () -> ResultAdapter.toArray(Arrays.asList("x"), Long.class));
    }
}
