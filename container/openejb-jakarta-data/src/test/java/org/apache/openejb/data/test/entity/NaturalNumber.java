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
package org.apache.openejb.data.test.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/**
 * A positive integer with the attributes the Jakarta Data TCK sorts and pages its natural numbers by.
 */
@Entity
public class NaturalNumber {

    public enum NumberType {
        ONE, PRIME, COMPOSITE
    }

    @Id
    private long id;

    private Short numBitsRequired;

    private long floorOfSquareRoot;

    private NumberType numType;

    public NaturalNumber() {
    }

    public NaturalNumber(final long id) {
        this.id = id;
        this.numBitsRequired = (short) (Long.SIZE - Long.numberOfLeadingZeros(id));
        this.floorOfSquareRoot = (long) Math.floor(Math.sqrt(id));
        this.numType = id == 1 ? NumberType.ONE : isPrime(id) ? NumberType.PRIME : NumberType.COMPOSITE;
    }

    private static boolean isPrime(final long n) {
        for (long i = 2; i * i <= n; i++) {
            if (n % i == 0) {
                return false;
            }
        }
        return true;
    }

    public long getId() {
        return id;
    }

    public Short getNumBitsRequired() {
        return numBitsRequired;
    }

    public long getFloorOfSquareRoot() {
        return floorOfSquareRoot;
    }

    public NumberType getNumType() {
        return numType;
    }
}
