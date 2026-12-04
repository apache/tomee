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
package org.apache.openejb.data.test;

import org.apache.openjpa.jdbc.sql.HSQLDictionary;
import org.apache.openjpa.jdbc.sql.SQLBuffer;

/**
 * An HSQLDB dictionary that rejects {@code NULLS FIRST} and {@code NULLS LAST}, like a database without that syntax,
 * so that a test fails if a query relies on it.
 */
public class NoNullsPrecedenceDictionary extends HSQLDictionary {

    @Override
    public void appendNullsPrecedence(final SQLBuffer buffer, final int precedence) {
        throw new UnsupportedOperationException("NULLS FIRST / NULLS LAST is not supported by this database");
    }
}
