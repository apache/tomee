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

import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.entity.Task;

import java.util.List;
import java.util.Optional;

/**
 * A repository whose lifecycle methods operate on two entity types, so it has no primary entity type.
 * Each of its query methods operates on the entity type it returns.
 */
@Repository
public interface PersonTaskRepository {

    @Insert
    Person add(Person person);

    @Insert
    Task[] addAll(Task... tasks);

    @Query("WHERE email = ?1")
    Optional<Person> withEmail(String email);

    @Find
    List<Task> tasks(@By("priority") int priority);

    Optional<Person> findByName(String name);

    Task[] findByCompletedTrueOrderByPriorityAsc();
}
