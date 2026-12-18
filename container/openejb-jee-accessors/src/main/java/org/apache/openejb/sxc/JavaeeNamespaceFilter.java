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

import javax.xml.XMLConstants;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.util.StreamReaderDelegate;

/**
 * @version $Rev$ $Date$
 */
public class JavaeeNamespaceFilter extends StreamReaderDelegate {
    /**
     * Some descriptors, such as those of the Faces 4.1 TCK, bind the XSI prefix to
     * {@code https://www.w3.org/2001/XMLSchema-instance}. Treat it as the XML Schema
     * instance namespace, so {@code xsi:schemaLocation} is ignored as usual instead of
     * failing as an unexpected attribute.
     */
    private static final String HTTPS_SCHEMA_INSTANCE_NS_URI = "https://www.w3.org/2001/XMLSchema-instance";

    public JavaeeNamespaceFilter(final XMLStreamReader streamReader) {
        super(streamReader);
    }

    @Override
    public String getNamespaceURI() {
        return "http://java.sun.com/xml/ns/javaee";
    }

    @Override
    public String getAttributeNamespace(final int index) {
        final String namespace = super.getAttributeNamespace(index);
        // the generated readers compare the namespace by reference, so return the constant
        return HTTPS_SCHEMA_INSTANCE_NS_URI.equals(namespace) ? XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI : namespace;
    }
}
