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

import jakarta.data.exceptions.DataException;
import jakarta.data.exceptions.EmptyResultException;
import jakarta.data.exceptions.NonUniqueResultException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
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
        assertThrows(DataException.class, () -> ResultAdapter.toArray(Arrays.asList("x"), Long.class));
        assertThrows(DataException.class, () -> ResultAdapter.toArray(Arrays.asList(1L), String.class));
    }

    @Test
    void toArrayNarrowsNumbersThatFit() {
        // COUNT and SUM results are Long, a repository method can return them as int[]
        assertArrayEquals(new int[]{3, 4}, (int[]) ResultAdapter.toArray(List.of(3L, 4L), int.class));
        assertArrayEquals(new Integer[]{3}, (Integer[]) ResultAdapter.toArray(List.of(3L), Integer.class));
        assertArrayEquals(new short[]{7}, (short[]) ResultAdapter.toArray(List.of(new BigDecimal("7.0")), short.class));
        assertArrayEquals(new long[]{5L}, (long[]) ResultAdapter.toArray(List.of(5), long.class));
        assertArrayEquals(new double[]{1.5, 2.0}, (double[]) ResultAdapter.toArray(List.of(1.5f, 2L), double.class),
            0.0);
        assertArrayEquals(new BigInteger[]{BigInteger.TEN},
            (BigInteger[]) ResultAdapter.toArray(List.of(10L), BigInteger.class));
        assertArrayEquals(new BigDecimal[]{BigDecimal.valueOf(2)},
            (BigDecimal[]) ResultAdapter.toArray(List.of(2L), BigDecimal.class));
    }

    @Test
    void toArrayRejectsNumbersThatDoNotFit() {
        assertThrows(DataException.class,
            () -> ResultAdapter.toArray(List.of((long) Integer.MAX_VALUE + 1), int.class));
        assertThrows(DataException.class, () -> ResultAdapter.toArray(List.of(1.5d), long.class));
        assertThrows(DataException.class, () -> ResultAdapter.toArray(List.of(Double.NaN), int.class));
        assertThrows(DataException.class, () -> ResultAdapter.toArray(List.of(1), boolean.class));
    }

    @Test
    void toArrayRejectsNullForPrimitiveComponentType() {
        assertThrows(DataException.class, () -> ResultAdapter.toArray(Arrays.asList(1L, null), long.class));
        assertArrayEquals(new Long[]{1L, null}, (Long[]) ResultAdapter.toArray(Arrays.asList(1L, null), Long.class));
    }
}
