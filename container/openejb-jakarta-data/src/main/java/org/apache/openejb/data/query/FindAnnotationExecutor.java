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

import jakarta.data.page.CursoredPage;
import jakarta.data.page.Page;
import jakarta.data.page.PageRequest;
import jakarta.data.page.impl.PageRecord;
import jakarta.data.repository.By;
import jakarta.data.repository.OrderBy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public final class FindAnnotationExecutor {

    private FindAnnotationExecutor() {
    }

    /**
     * Builds the JPQL string for a @Find-annotated method. Cacheable — depends only on method metadata.
     */
    public static <T> String buildJpql(final Method method, final Class<T> entityClass) {
        final StringBuilder jpql = new StringBuilder("SELECT e FROM ")
            .append(entityClass.getSimpleName()).append(" e");

        final Parameter[] parameters = method.getParameters();
        final List<String> conditions = new ArrayList<>();

        for (int i = 0; i < parameters.length; i++) {
            if (CriteriaQueryBuilder.isSpecialParameter(parameters[i].getType())) {
                continue;
            }
            final By by = parameters[i].getAnnotation(By.class);
            final String property = by != null ? by.value() : parameters[i].getName();
            conditions.add("e." + property + " = :p" + i);
        }

        if (!conditions.isEmpty()) {
            jpql.append(" WHERE ").append(String.join(" AND ", conditions));
        }

        // Handle @OrderBy annotation(s) on the method
        final OrderBy[] orderBys = method.getAnnotationsByType(OrderBy.class);
        if (orderBys != null && orderBys.length > 0) {
            jpql.append(" ORDER BY ");
            for (int i = 0; i < orderBys.length; i++) {
                if (i > 0) {
                    jpql.append(", ");
                }
                CriteriaQueryBuilder.appendSortExpression(jpql, "e", orderBys[i].value(),
                    orderBys[i].ignoreCase(), !orderBys[i].descending());
            }
        }

        return jpql.toString();
    }

    /**
     * Executes a @Find-annotated method using the given (cached) JPQL string.
     */
    public static <T> Object execute(final EntityManager em, final Method method, final Object[] args,
                                     final Class<T> entityClass, final String jpql) {
        if (CursoredPage.class.isAssignableFrom(method.getReturnType())) {
            final int orderBy = jpql.indexOf(" ORDER BY ");
            return CursoredPageExecutor.execute(em, new CursoredPageExecutor.CursorQuery(entityClass,
                orderBy < 0 ? jpql : jpql.substring(0, orderBy), "e",
                CursoredPageExecutor.combine(CursoredPageExecutor.orderBySorts(method), args), buildCountJpql(jpql), 0,
                query -> {
                    bindParameters(query, method, args);
                    return true;
                }), args);
        }

        // Sort, Order and Sort... parameters come after the @OrderBy sort criteria
        final String sortedJpql = CriteriaQueryBuilder.appendSorts(jpql, "e", CriteriaQueryBuilder.dynamicSorts(args));
        final TypedQuery<T> query = em.createQuery(sortedJpql, entityClass);
        bindParameters(query, method, args);

        CriteriaQueryBuilder.applyPagination(query, args);

        if (Page.class.isAssignableFrom(method.getReturnType())) {
            final PageRequest pageRequest = pageRequest(args);
            final List<T> content = query.getResultList();
            // the total is only counted when the page request asks for it, -1 means it is unavailable
            long total = -1;
            if (pageRequest.requestTotal()) {
                final TypedQuery<Long> countQuery = em.createQuery(buildCountJpql(jpql), Long.class);
                bindParameters(countQuery, method, args);
                total = countQuery.getSingleResult();
            }
            return new PageRecord<>(pageRequest, content, total);
        }

        return adaptResult(method, query);
    }

    private static void bindParameters(final jakarta.persistence.Query query, final Method method,
                                       final Object[] args) {
        final Parameter[] parameters = method.getParameters();
        for (int i = 0; i < parameters.length; i++) {
            if (CriteriaQueryBuilder.isSpecialParameter(parameters[i].getType())) {
                continue;
            }
            query.setParameter("p" + i, args[i]);
        }
    }

    /**
     * Turns the (cached) find query into the query that counts its results.
     */
    static String buildCountJpql(final String jpql) {
        final int orderBy = jpql.indexOf(" ORDER BY ");
        final String unsorted = orderBy < 0 ? jpql : jpql.substring(0, orderBy);
        return "SELECT COUNT(e)" + unsorted.substring("SELECT e".length());
    }

    private static PageRequest pageRequest(final Object[] args) {
        if (args != null) {
            for (final Object arg : args) {
                if (arg instanceof PageRequest pageRequest) {
                    return pageRequest;
                }
            }
        }
        return PageRequest.ofPage(1);
    }

    @SuppressWarnings("unchecked")
    private static <T> Object adaptResult(final Method method, final TypedQuery<T> query) {
        final Class<?> returnType = method.getReturnType();

        if (List.class.isAssignableFrom(returnType) || Collection.class.isAssignableFrom(returnType)) {
            return query.getResultList();
        }

        if (Stream.class.isAssignableFrom(returnType)) {
            return query.getResultList().stream();
        }

        if (Optional.class.isAssignableFrom(returnType)) {
            return ResultAdapter.optionalResult(query.getResultList(), method);
        }

        if (returnType.isArray()) {
            return ResultAdapter.toArray(query.getResultList(), returnType.getComponentType());
        }

        // Single result
        return ResultAdapter.singleResult(query.getResultList(), method);
    }
}
