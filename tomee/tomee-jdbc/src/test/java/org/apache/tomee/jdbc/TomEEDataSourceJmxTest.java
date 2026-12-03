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
package org.apache.tomee.jdbc;

import org.junit.Test;

import javax.management.MBeanServer;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TomEEDataSourceJmxTest {
    private static final String NAME = "TomEEDataSourceJmxTest";
    private static final int INITIAL_SIZE = 2;

    @Test
    public void onlyTomEEPoolMBeanIsRegistered() throws Throwable {
        final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
        final ObjectName tomeePool = new ObjectName("openejb.management:ObjectType=datasources,DataSource=" + NAME);

        final Properties properties = new Properties();
        properties.setProperty("JdbcDriver", "org.hsqldb.jdbcDriver");
        properties.setProperty("JdbcUrl", "jdbc:hsqldb:mem:" + NAME);
        properties.setProperty("username", "sa");
        properties.setProperty("password", "");
        properties.setProperty("InitialSize", Integer.toString(INITIAL_SIZE));

        final TomEEDataSourceCreator creator = new TomEEDataSourceCreator();
        final TomEEDataSourceCreator.TomEEDataSource ds =
                (TomEEDataSourceCreator.TomEEDataSource) creator.pool(NAME, "org.hsqldb.jdbcDriver", properties);
        try {
            assertTrue(server.isRegistered(tomeePool));
            assertEquals("connections created with the pool are published below TomEE's pool MBean",
                    INITIAL_SIZE, connectionMBeans(server).size());
            assertTrue(tomcatJdbcMBeans(server).isEmpty());

            // tomcat-jdbc's own registration callbacks, as a container driving the DataSource as an MBean calls them
            final ObjectName dataSourceName = new ObjectName("Catalina:type=DataSource,class=javax.sql.DataSource,name=\"" + NAME + "\"");
            assertEquals(dataSourceName, ds.preRegister(server, dataSourceName));
            ds.postRegister(Boolean.TRUE);
            try (Connection connection = ds.getConnection()) {
                assertTrue(connection.isValid(1));
            }
            assertTrue("tomcat-jdbc must not publish its own pool MBean", tomcatJdbcMBeans(server).isEmpty());
            ds.preDeregister();
            ds.postDeregister();

            assertTrue(server.isRegistered(tomeePool));
        } finally {
            creator.destroy(ds);
        }

        assertFalse(server.isRegistered(tomeePool));
        assertTrue(connectionMBeans(server).isEmpty());
        assertTrue(tomcatJdbcMBeans(server).isEmpty());
    }

    private static Set<ObjectName> connectionMBeans(final MBeanServer server) throws MalformedObjectNameException {
        return server.queryNames(new ObjectName("openejb.management:ObjectType=datasources,DataSource=" + NAME + ",connections=*"), null);
    }

    private static Set<ObjectName> tomcatJdbcMBeans(final MBeanServer server) throws MalformedObjectNameException {
        return server.queryNames(new ObjectName("tomcat.jdbc:*"), null);
    }
}
