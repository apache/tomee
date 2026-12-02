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

import jakarta.data.Sort;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.DataRepository;
import jakarta.data.repository.Param;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import org.apache.openejb.data.test.entity.Person;

import java.util.List;
import java.util.Optional;

/**
 * {@code @Query} methods in the abbreviated JDQL syntax. The named parameters without {@link Param}
 * bind by the parameter names that the {@code -parameters} compiler option keeps.
 */
@Repository
public interface PersonJdqlRepository extends DataRepository<Person, Long> {

    @Query(" ")
    Person[] all(Sort<?>... sorts);

    @Query("SELECT name WHERE age >= :minAge ORDER BY name ASC")
    List<String> namesOfAgeAtLeast(int minAge);

    @Query("select age order by age desc")
    int[] agesDescending();

    @Query("SELECT COUNT(THIS) WHERE email LIKE '%name%'")
    long countWithNameInEmail();

    @Query("Select email Where THIS.name = ?1")
    Optional<String> emailOf(String name);

    @Query("WHERE (name = :name OR age < :maxAge) AND email IS NOT NULL ORDER BY age DESC")
    List<Person> namedOrYoungerThan(String name, @Param("maxAge") int maximumAge);

    @Query("FROM Person WHERE age BETWEEN ?1 AND ?2 ORDER BY age")
    List<Person> agedBetween(int min, int max);

    @Query("SELECT name WHERE age BETWEEN ?1 AND ?2 ORDER BY age, name")
    Page<String> namesPage(int min, int max, PageRequest pageRequest);

    // the attributes of a subquery belong to its own entity, the attributes only Person has correlate it
    @Query("SELECT name WHERE age > (SELECT AVG(age) FROM Person) ORDER BY name")
    List<String> namesOlderThanAverage();

    @Query("SELECT name WHERE age > (SELECT MAX(priority) FROM Task WHERE completed = false) ORDER BY name")
    List<String> namesOlderThanOpenPriorities();

    @Query("SELECT name WHERE EXISTS (SELECT id FROM Task WHERE title = name AND priority >= ?1) ORDER BY name")
    List<String> namesOfTaskTitles(int minPriority);

    @Query("SELECT name WHERE NOT EXISTS (SELECT t FROM Task t WHERE t.title = name) ORDER BY name")
    List<String> namesWithoutTask();

    // p.id <> id compares with the id of the person the outer query ranges over
    @Query("SELECT name WHERE age IN (SELECT p.age FROM Person p WHERE p.id <> id) ORDER BY name")
    List<String> namesSharingTheirAge();

    // single values: the selected value itself, not whether a row exists
    @Query("SELECT t.completed FROM Task t WHERE t.title = ?1")
    boolean taskCompleted(String title);

    @Query("SELECT age WHERE name = ?1")
    int ageOf(String name);

    @Query("SELECT name WHERE name = ?1")
    boolean nameAsBoolean(String name);

    @Query("UPDATE Person SET age = age + :years WHERE name = :name")
    int birthday(String name, int years);

    @Query("UPDATE Person SET email = ?2 WHERE name = ?1")
    boolean changeEmail(String name, String email);

    @Query("DELETE FROM Person WHERE age > ?1")
    long deleteOlderThan(int age);

    @Query("DELETE FROM Person")
    void deleteEverything();
}
