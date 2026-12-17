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

package org.apache.openejb.assembler.classic;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

public class PersistenceUnitInfo extends InfoObject {
    public String id;
    public String name;
    public String provider;
    public final List<String> qualifiers = new ArrayList<>(); // persistence.xml <qualifier> (JPA 3.2 CDI integration)
    public String scope; // persistence.xml <scope> (JPA 3.2 CDI integration)
    public String transactionType;
    public String jtaDataSource;
    public String nonJtaDataSource;
    public final List<String> mappingFiles = new ArrayList<>();
    public final List<String> jarFiles = new ArrayList<>();
    public final List<String> classes = new ArrayList<>();
    public boolean excludeUnlistedClasses;
    public final Properties properties = new Properties();
    public String persistenceUnitRootUrl;
    public final Set<String> watchedResources = new TreeSet<>();
    public String persistenceXMLSchemaVersion;
    public String sharedCacheMode;
    public String validationMode;
    public String webappName; // used in ear to start webapp emf
}
