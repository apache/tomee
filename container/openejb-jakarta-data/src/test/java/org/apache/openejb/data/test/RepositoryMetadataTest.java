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

import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.BasicRepository;
import jakarta.data.repository.By;
import jakarta.data.repository.CrudRepository;
import jakarta.data.repository.DataRepository;
import jakarta.data.repository.Delete;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.data.repository.Update;
import org.apache.openejb.data.meta.RepositoryMetadata;
import org.apache.openejb.data.test.entity.Nickname;
import org.apache.openejb.data.test.entity.Person;
import org.apache.openejb.data.test.entity.Task;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepositoryMetadataTest {

    // -- Test interfaces --

    @Repository
    interface PersonCrudRepo extends CrudRepository<Person, Long> {
    }

    @Repository
    interface PersonBasicRepo extends BasicRepository<Person, Long> {
    }

    @Repository
    interface PersonDataRepo extends DataRepository<Person, Long> {
    }

    @Repository(dataStore = "myPU")
    interface PersonWithDataStore extends CrudRepository<Person, Long> {
    }

    // Intermediate interface (no type args, just extends)
    interface IntermediateRepo extends CrudRepository<Person, Long> {
    }

    @Repository
    interface ExtendedIntermediateRepo extends IntermediateRepo {
    }

    @Repository(dataStore = "")
    interface EmptyDataStoreRepo extends DataRepository<Person, Long> {
    }

    @Repository
    interface LifecycleRepo {
        @Insert
        void add(List<Person> people);

        @Update
        Person[] modify(Person... people);

        @Save
        Person store(Person person);

        @Delete
        void remove(Iterable<Person> people);

        @Delete
        long removeByName(@By("name") String name);

        long countByAge(int age);
    }

    @Repository
    interface MultipleEntityRepo {
        @Insert
        Person add(Person person);

        @Insert
        Task[] addAll(Task... tasks);

        @Query("WHERE email = ?1")
        Optional<Person> withEmail(String email);

        Page<Task> findByPriority(int priority, PageRequest pageRequest);

        long countByTitle(String title);
    }

    @Repository
    interface ValueParameterRepo {
        @Delete
        void remove(Nickname nickname);

        @Query("FROM Person WHERE age >= ?1")
        List<Person> atLeast(int age);

        List<Person> findByName(String name);
    }

    @Repository
    interface QueryOnlyRepo {
        @Query("SELECT COUNT(p) FROM Person p")
        long countPeople();
    }

    // -- Tests: CrudRepository --

    @Test
    void resolvesEntityClassFromCrudRepository() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonCrudRepo.class);
        assertEquals(Person.class, meta.getEntityClass());
    }

    @Test
    void returnsRepositoryInterface() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonCrudRepo.class);
        assertEquals(PersonCrudRepo.class, meta.getRepositoryInterface());
    }

    // -- Tests: BasicRepository --

    @Test
    void resolvesEntityClassFromBasicRepository() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonBasicRepo.class);
        assertEquals(Person.class, meta.getEntityClass());
    }

    // -- Tests: DataRepository --

    @Test
    void resolvesEntityClassFromDataRepository() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonDataRepo.class);
        assertEquals(Person.class, meta.getEntityClass());
    }

    // -- Tests: dataStore --

    @Test
    void extractsDataStoreValue() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonWithDataStore.class);
        assertEquals("myPU", meta.getDataStore());
    }

    @Test
    void defaultDataStoreIsEmpty() {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonCrudRepo.class);
        assertEquals("", meta.getDataStore());
    }

    @Test
    void emptyDataStoreAnnotation() {
        final RepositoryMetadata meta = new RepositoryMetadata(EmptyDataStoreRepo.class);
        assertEquals("", meta.getDataStore());
    }

    // -- Tests: intermediate interface hierarchy --

    @Test
    void resolvesTypesFromIntermediateInterface() {
        final RepositoryMetadata meta = new RepositoryMetadata(ExtendedIntermediateRepo.class);
        assertEquals(Person.class, meta.getEntityClass());
    }

    // -- Tests: repositories without a DataRepository supertype --

    @Test
    void resolvesPrimaryEntityFromLifecycleMethods() throws Exception {
        final RepositoryMetadata meta = new RepositoryMetadata(LifecycleRepo.class);
        assertEquals(Person.class, meta.getEntityClass());
        assertEquals(Person.class, meta.getEntityClass(LifecycleRepo.class.getMethod("countByAge", int.class)));
    }

    @Test
    void lifecycleMethodsWithDifferentEntitiesHaveNoPrimaryEntity() throws Exception {
        final RepositoryMetadata meta = new RepositoryMetadata(MultipleEntityRepo.class);
        assertEquals(Object.class, meta.getEntityClass());
        assertEquals(Person.class, meta.getEntityClass(MultipleEntityRepo.class.getMethod("add", Person.class)));
        assertEquals(Task.class, meta.getEntityClass(MultipleEntityRepo.class.getMethod("addAll", Task[].class)));
        assertEquals(Person.class, meta.getEntityClass(MultipleEntityRepo.class.getMethod("withEmail", String.class)));
        assertEquals(Task.class, meta.getEntityClass(
            MultipleEntityRepo.class.getMethod("findByPriority", int.class, PageRequest.class)));
        assertEquals(Object.class, meta.getEntityClass(MultipleEntityRepo.class.getMethod("countByTitle", String.class)));
    }

    @Test
    void repositoryWithoutLifecycleMethodsHasNoPrimaryEntity() throws Exception {
        final RepositoryMetadata meta = new RepositoryMetadata(QueryOnlyRepo.class);
        assertEquals(Object.class, meta.getEntityClass());
        assertEquals(Object.class, meta.getEntityClass(QueryOnlyRepo.class.getMethod("countPeople")));
    }

    @Test
    void supertypeEntityTakesPrecedence() throws Exception {
        final RepositoryMetadata meta = new RepositoryMetadata(PersonCrudRepo.class);
        assertEquals(Person.class, meta.getEntityClass(PersonCrudRepo.class.getMethod("findAll")));
    }

    @Test
    void lifecycleParameterThatIsNotAnEntityIsNoPrimaryEntity() throws Exception {
        final RepositoryMetadata meta = new RepositoryMetadata(ValueParameterRepo.class);
        assertEquals(Object.class, meta.getEntityClass());
        assertEquals(Object.class, RepositoryMetadata.resolveEntityClass(ValueParameterRepo.class));
        assertEquals(Person.class, meta.getEntityClass(ValueParameterRepo.class.getMethod("atLeast", int.class)));
        assertEquals(Person.class, meta.getEntityClass(ValueParameterRepo.class.getMethod("findByName", String.class)));
    }

    @Test
    void declaredEntityComesOnlyFromDataRepositorySupertype() {
        assertEquals(Person.class, RepositoryMetadata.resolveDeclaredEntityClass(PersonCrudRepo.class));
        assertEquals(Person.class, RepositoryMetadata.resolveDeclaredEntityClass(ExtendedIntermediateRepo.class));
        assertEquals(Object.class, RepositoryMetadata.resolveDeclaredEntityClass(LifecycleRepo.class));
        assertEquals(Person.class, RepositoryMetadata.resolveEntityClass(LifecycleRepo.class));
        assertEquals(Object.class, RepositoryMetadata.resolveDeclaredEntityClass(ValueParameterRepo.class));
    }
}
