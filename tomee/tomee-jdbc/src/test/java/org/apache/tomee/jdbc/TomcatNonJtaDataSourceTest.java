/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.tomee.jdbc;

import org.apache.openejb.jee.EjbJar;
import org.apache.openejb.junit.ApplicationComposer;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.apache.openejb.testng.PropertiesBuilder;
import org.junit.Test;
import org.junit.runner.RunWith;

import jakarta.annotation.Resource;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A DataSource that is not JTA managed is not wrapped, so the properties of the resource are applied to it again
 * when its pool is already running.
 */
@RunWith(ApplicationComposer.class)
public class TomcatNonJtaDataSourceTest {
    private static final String URL = "jdbc:hsqldb:mem:nonJta";

    @Resource(name = "nonJta")
    private DataSource ds;

    @Module
    public EjbJar mandatory() {
        return new EjbJar();
    }

    @Configuration
    public Properties props() {
        return new PropertiesBuilder()
                .p("openejb.jdbc.datasource-creator", TomEEDataSourceCreator.class.getName())
                .p("nonJta", "new://Resource?type=DataSource")
                .p("nonJta.JdbcDriver", "org.hsqldb.jdbcDriver")
                .p("nonJta.JdbcUrl", URL)
                .p("nonJta.JtaManaged", "false")
                .p("nonJta.InitialSize", "2")
                .p("nonJta.FairQueue", "false")
                .p("nonJta.IgnoreExceptionOnPreLoad", "true")
                .p("nonJta.JmxEnabled", "false")
                .build();
    }

    @Test
    public void startTimeProperties() throws SQLException {
        final TomEEDataSourceCreator.TomEEDataSource tds = TomEEDataSourceCreator.TomEEDataSource.class.cast(ds);

        assertEquals(2, tds.getPool().getSize());
        assertEquals(2, tds.getInitialSize());
        assertFalse(tds.isFairQueue());
        assertTrue(tds.isIgnoreExceptionOnPreLoad());
        assertFalse(tds.isJmxEnabled());
        try (final Connection connection = ds.getConnection()) {
            assertEquals(URL, connection.getMetaData().getURL());
        }
    }

    @Test
    public void configurationIsReadOnlyWithoutPool() throws SQLException {
        final TomEEDataSourceCreator.TomEEPoolProperties properties = new TomEEDataSourceCreator.TomEEPoolProperties();
        properties.setDriverClassName("org.hsqldb.jdbcDriver");
        properties.setUrl("jdbc:hsqldb:mem:missing;ifexists=true");
        properties.setInitialSize(1);
        final TomEEDataSourceCreator.TomEEDataSource failed = new TomEEDataSourceCreator.TomEEDataSource(properties, "failed");

        failed.setUrl(URL);
        try (final Connection connection = failed.getConnection()) {
            fail("connected to " + connection.getMetaData().getURL());
        } catch (final SQLException expected) {
            // the database of the original configuration doesn't exist
        } finally {
            failed.close(true);
        }
    }
}
