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
package org.apache.openejb.sxc;

import org.apache.openejb.jee.FacesConfig;
import org.junit.Test;

import java.net.URL;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class FacesConfig22Test {
    @Test
    public void unmarshallFacesConfig22() throws Exception {
        final URL url = getClass().getClassLoader().getResource("a-faces-config-22.xml");
        final FacesConfig facesConfig = FacesConfigXml.unmarshal(url);
        assertNotNull(facesConfig);
    }

    @Test
    public void unmarshallFacesConfigWithHttpsXsiNamespace() throws Exception {
        final URL url = getClass().getClassLoader().getResource("faces-config-https-xsi.xml");
        final FacesConfig facesConfig = FacesConfigXml.unmarshal(url);
        assertNotNull(facesConfig);
        assertEquals("4.0", facesConfig.getVersion());
    }
}
