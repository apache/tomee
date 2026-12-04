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

import jakarta.data.Limit;
import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.By;
import jakarta.data.repository.CrudRepository;
import jakarta.data.repository.Find;
import jakarta.data.repository.OrderBy;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import org.apache.openejb.data.test.entity.Task;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

@Repository
public interface TaskRepository extends CrudRepository<Task, Long> {

    // StartsWith operator
    List<Task> findByTitleStartsWith(String prefix);

    // EndsWith operator
    List<Task> findByTitleEndsWith(String suffix);

    // Between operator
    List<Task> findByPriorityBetween(int low, int high);

    // In operator
    List<Task> findByPriorityIn(List<Integer> priorities);

    // Or connector
    List<Task> findByCompletedTrueOrPriorityGreaterThan(int priority);

    // True operator
    List<Task> findByCompletedTrue();

    // False operator
    List<Task> findByCompletedFalse();

    // Not operator
    List<Task> findByTitleNot(String title);

    // Combined And + Or
    List<Task> findByTitleStartsWithAndCompletedFalse(String prefix);

    // OrderBy with descending
    @OrderBy(value = "priority", descending = true)
    List<Task> findByCompletedFalseOrderByPriorityDesc();

    // Limit parameter support
    List<Task> findByCompletedFalseOrderByPriorityAsc(Limit limit);

    // Sort parameter support
    List<Task> findByCompletedFalse(Sort<Task> sort);

    // Order parameter support
    List<Task> findByCompletedFalse(Order<Task> order);

    // PageRequest parameter support returning Page
    Page<Task> findByCompletedFalse(PageRequest pageRequest, Order<Task> order);

    // Multiple order clauses in method name
    List<Task> findByCompletedFalseOrderByPriorityDescTitleAsc();

    // First keyword
    Task findFirstByCompletedFalseOrderByPriorityDesc();

    List<Task> findFirst2ByCompletedFalseOrderByPriorityAsc();

    Optional<Task> findFirstByTitleStartsWith(String prefix, Sort<Task> sort);

    List<Task> findFirst3OrderByPriorityDesc();

    // First and Limit must not be combined
    List<Task> findFirst2ByCompletedFalse(Limit limit);

    // IgnoreCase modifier
    List<Task> findByTitleIgnoreCase(String title);

    List<Task> findByTitleIgnoreCaseStartsWith(String prefix);

    List<Task> findByTitleIgnoreCaseBetween(String low, String high);

    long countByDescriptionIgnoreCaseContains(String text);

    // Negated operators
    List<Task> findByPriorityNotIn(List<Integer> priorities);

    List<Task> findByTitleNotLike(String pattern);

    List<Task> findByPriorityNotBetween(int low, int high);

    List<Task> findByPriorityNotEqual(int priority);

    List<Task> findByPriorityNotGreaterThan(int priority);

    List<Task> findByCompletedNotTrue();

    List<Task> findByTitleIgnoreCaseNotStartsWith(String prefix);

    List<Task> findByTitleIgnoreCaseNotIn(List<String> titles);

    // IgnoreCase In is expanded per invocation to one comparison per element
    List<Task> findByTitleIgnoreCaseIn(List<String> titles);

    List<Task> findByTitleIgnoreCaseInAndPriorityGreaterThan(List<String> titles, int priority);

    long countByTitleIgnoreCaseIn(List<String> titles);

    boolean existsByTitleIgnoreCaseIn(List<String> titles);

    long deleteByTitleIgnoreCaseIn(List<String> titles);

    Page<Task> findByTitleIgnoreCaseInOrderByPriorityAsc(List<String> titles, PageRequest pageRequest);

    CursoredPage<Task> findByTitleIgnoreCaseInOrderByPriorityDesc(List<String> titles, PageRequest pageRequest);

    List<Task> findByTitleIn(List<String> titles);

    // an empty In collection matches nothing, the other conditions still apply
    long countByPriorityIn(List<Integer> priorities);

    List<Task> findByPriorityInOrTitle(List<Integer> priorities, String title);

    List<Task> findByTitleIgnoreCaseInOrPriority(List<String> titles, int priority);

    List<Task> findByTitleIgnoreCaseNotInOrPriority(List<String> titles, int priority);

    // the value of Contains, StartsWith and EndsWith can be a pattern
    List<Task> findByTitleContains(String part);

    List<Task> findByTitleNotContains(String part);

    List<Task> findByTitleIgnoreCaseContains(String part);

    List<Task> findByTitleIgnoreCaseNotEndsWith(String suffix);

    List<Task> findByTitleLike(String pattern);

    // Static sort first, then dynamic sorts
    List<Task> findByCompletedFalseOrderByPriorityAsc(Order<Task> order);

    Page<Task> findByCompletedFalseOrderByCompletedAsc(PageRequest pageRequest, Order<Task> order);

    List<Task> findByPriorityLessThanEqual(int max, Sort<?>... sorts);

    @Find
    @OrderBy("completed")
    List<Task> withDescription(@By("description") String description, Order<Task> order);

    @Find
    Page<Task> pageWithDescription(@By("description") String description, PageRequest pageRequest,
                                   Sort<?>... sorts);

    @Query("SELECT t FROM Task t WHERE t.priority <= ?1 ORDER BY t.completed DESC")
    List<Task> upToPriority(int max, Sort<?>... sorts);

    @Query("WHERE description = ?1")
    List<Task> describedAs(String description, Order<Task> order);

    // @OrderBy on @Query methods whose query has no ORDER BY clause
    @Query("WHERE completed = false")
    @OrderBy(value = "priority", descending = true)
    @OrderBy("title")
    List<Task> incomplete(Sort<?>... sorts);

    @Query("SELECT t FROM Task t WHERE t.completed = false")
    @OrderBy(value = "priority", descending = true)
    @OrderBy("title")
    Stream<Task> incompleteStream();

    @Query("WHERE completed = false")
    @OrderBy(value = "priority", descending = true)
    @OrderBy("title")
    Task[] incompleteArray();

    @Query("WHERE completed = false")
    @OrderBy(value = "priority", descending = true)
    @OrderBy("title")
    Optional<Task> mostImportantIncomplete(Limit limit);

    @Query("WHERE completed = false")
    @OrderBy("priority")
    @OrderBy(value = "title", descending = true)
    Task leastImportantIncomplete(Limit limit);

    @Query("SELECT title FROM Task WHERE completed = false")
    @OrderBy("title")
    List<String> incompleteTitles();

    @Query("WHERE completed = false ORDER BY title")
    @OrderBy("priority")
    List<Task> orderByTwice();

    // ordinal parameters map to the position of the method parameter
    @Query("WHERE description = ?2")
    @OrderBy("title")
    Page<Task> describedAsPage(PageRequest pageRequest, String description);

    @Query("SELECT t FROM Task t WHERE t.priority >= ?2 AND t.priority <= ?4")
    List<Task> priorityWithin(Sort<Task> sort, int min, Limit limit, int max);

    // numeric results converted to the component type of the array
    @Query("SELECT COUNT(t) FROM Task t GROUP BY t.priority ORDER BY t.priority")
    int[] countsByPriority();

    @Query("SELECT t.title FROM Task t ORDER BY t.title")
    int[] titlesAsNumbers();
}
