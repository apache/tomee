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

import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.page.CursoredPage;
import jakarta.data.page.PageRequest;
import jakarta.data.repository.BasicRepository;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.OrderBy;
import jakarta.data.repository.Param;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import org.apache.openejb.data.test.entity.NaturalNumber;

@Repository
public interface NaturalNumberRepository extends BasicRepository<NaturalNumber, Long> {

    CursoredPage<NaturalNumber> findByFloorOfSquareRootNotAndIdLessThanOrderByNumBitsRequiredDesc(
        long excludeSqrt, long exclusiveMax, PageRequest pagination, Order<NaturalNumber> order);

    CursoredPage<NaturalNumber> findByFloorOfSquareRootOrderByIdAsc(long sqrtFloor, PageRequest pagination);

    CursoredPage<NaturalNumber> findByNumTypeAndNumBitsRequiredLessThan(NaturalNumber.NumberType type, short bitsUnder,
                                                                        Order<NaturalNumber> order,
                                                                        PageRequest pagination);

    CursoredPage<NaturalNumber> findByIdLessThan(long exclusiveMax, PageRequest pagination);

    @Query("WHERE numBitsRequired = :bits OR numType = :type AND id < :xmax")
    CursoredPage<NaturalNumber> withBitCountOrOfTypeAndBelow(@Param("bits") short bitsRequired,
                                                             @Param("type") NaturalNumber.NumberType numberType,
                                                             @Param("xmax") long exclusiveMax,
                                                             Sort<NaturalNumber> sort1, Sort<NaturalNumber> sort2,
                                                             PageRequest pageRequest);

    @Query("FROM NaturalNumber WHERE id BETWEEN ?1 AND ?2")
    @OrderBy(value = "numBitsRequired", descending = true)
    @OrderBy("id")
    CursoredPage<NaturalNumber> between(long min, long max, PageRequest pageRequest);

    @Query("FROM NaturalNumber WHERE id < ?1 ORDER BY id")
    CursoredPage<NaturalNumber> belowSorted(long exclusiveMax, PageRequest pageRequest);

    @Find
    @OrderBy("floorOfSquareRoot")
    @OrderBy(value = "id", descending = true)
    CursoredPage<NaturalNumber> ofType(@By("numType") NaturalNumber.NumberType type, PageRequest pageRequest);
}
