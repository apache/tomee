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
package org.apache.openejb.data.test.repo;

import jakarta.data.repository.Delete;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import org.apache.openejb.data.test.entity.Nickname;
import org.apache.openejb.data.test.entity.Person;

import java.util.List;

/**
 * A repository without a {@code DataRepository} supertype whose only lifecycle-style method takes a value
 * type that is not an entity. It has no primary entity type and must still be registered as a bean.
 */
@Repository
public interface PersonNicknameRepository {

    @Delete
    void remove(Nickname nickname);

    @Query("FROM Person WHERE age >= ?1 ORDER BY age")
    List<Person> atLeast(int age);

    List<Person> findByName(String name);
}
