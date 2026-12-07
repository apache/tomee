/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package commands

import org.apache.tomee.installer.Installer
import org.apache.tomee.installer.Paths
import org.apache.tools.ant.taskdefs.optional.net.SetProxy

class SetupCommand {

    def pom
    def log
    def project
    AntBuilder ant
    def properties

    def require(String name) {
        assert name != null

        def value = properties.getProperty(name)
        if (!value || value == 'null') value = project.properties.getProperty(name)
        if (!value || value == 'null') value = System.properties.getProperty(name)
        if (value == 'null') value = null
        log.debug("Require property $name = $value")

        if (!value) {
            throw new Exception("Missing required property: $name (resolved to null)" as String)
        }
        return value
    }

    def deleteWithRetry = {
        try {
            ant.delete(it)
        } catch (e) {
            System.gc()
            log.warn("RETRY Deleting: ${it}")
            ant.delete(it)
        }
    }

    def execute() {
        String tomcatVersion = require('tomcat.version')
        System.setProperty('tomcat.version', tomcatVersion)

        String tomeeVersion = require('tomee.version')
        System.setProperty('tomee.version', tomeeVersion)

        String proxyHost = pom.settings.activeProxy?.host ?: ''
        String proxyPort = pom.settings.activeProxy?.port ?: ''
        if (proxyHost && proxyPort) {
            log.info("Setting proxy host=${proxyHost} and proxy port=${proxyPort}")
            new SetProxy(
                    proxyHost: proxyHost,
                    proxyPort: proxyPort as int,
                    proxyUser: pom.settings.activeProxy.username ?: '',
                    proxyPassword: pom.settings.activeProxy.password ?: '',
                    nonProxyHosts: pom.settings.activeProxy.nonProxyHosts ?: ''
            ).execute()
        }

        def workDir = require('tomee.workdir')
        def webapp = require('tomee.webapp')

        def dest = "${workDir}/apache-tomcat-${tomcatVersion}.zip" as String
        def catalinaHome = "${workDir}/apache-tomcat-${tomcatVersion}" as String
        System.setProperty('catalina.home', catalinaHome)
        System.setProperty('catalina.base', catalinaHome)

        log.info("extracting ${catalinaHome}")
        ant.unzip(src: dest, dest: "${workDir}")

        if (tomcatVersion.endsWith("-SNAPSHOT")) {
            def extractedFolder = "${workDir}/apache-tomcat-${tomcatVersion.replace('-SNAPSHOT', '-dev')}"
            def renamedFolder = "${workDir}/apache-tomcat-${tomcatVersion}"
            log.info("Renaming extracted folder to ${renamedFolder}")

            def extractedDir = new File(extractedFolder)
            def renamedDir = new File(renamedFolder)

            if (extractedDir.exists()) {
                boolean renamed = extractedDir.renameTo(renamedDir)
                if (renamed) {
                   log.info("Folder renamed and catalina.home updated to ${renamedFolder}")
                } else {
                    log.error("Failed to rename folder from ${extractedFolder} to ${renamedFolder}")
                }
            } else {
                log.error("The extracted folder does not exist: ${extractedFolder}")
            }

        }

        log.info('Deploying the tomee war')
        def localRepo = pom.settings.localRepository
        ant.unzip(src: "${localRepo}/org/apache/tomee/${webapp}/${tomeeVersion}/${webapp}-${tomeeVersion}.zip",
                dest: "${workDir}/apache-tomcat-${tomcatVersion}/webapps/tomee")

        log.info("Installing to: ${catalinaHome}")


        Paths paths = new Paths(new File("${catalinaHome}/webapps/tomee" as String))
        Installer installer = new Installer(paths, properties, true)
        installer.installFull()

        // clean up duplicate jars since in TomEE it is useless
        // = gain of space ;)
        deleteWithRetry(file: paths.getOpenEJBTomcatLoaderJar())
        deleteWithRetry(file: paths.findTomEELibJar("openejb-javaagent-${tomeeVersion}.jar" as String))
        // we need the one without version

        deleteWithRetry(file: paths.findOpenEJBWebJar('tomee-loader'))
        deleteWithRetry(file: paths.findOpenEJBWebJar('swizzle'))
        deleteWithRetry(file: paths.findTomEELibJar('jakarta.activation-api'))

        // the combined jakartaee-api jar also carries optional technologies a distribution
        // may not implement (Jakarta Batch and Messaging in the Web Profile ones), drop them
        def apiExcludes = properties.getProperty('tomee.api.excludes')
        if (apiExcludes) {
            stripApi(paths.findTomEELibJar('jakartaee-api'), apiExcludes as String)
        }

        log.info('Assigning execute privileges to scripts in Tomcat bin directory')
        ant.chmod(dir: "${workDir}/apache-tomcat-${tomcatVersion}/bin", perm: 'u+x', includes: '**/*.sh')

        deleteWithRetry(dir: "${workDir}/apache-tomcat-${tomcatVersion}/webapps/examples")
        deleteWithRetry(dir: "${workDir}/apache-tomcat-${tomcatVersion}/webapps/tomee")
    }

    def stripApi(File api, String excludes) {
        if (api == null || !api.exists()) {
            throw new Exception('No jakartaee-api jar to strip in the TomEE lib folder')
        }

        log.info("Removing ${excludes} from ${api.name}")
        def stripped = new File(api.parentFile, "${api.name}.stripped" as String)
        ant.zip(destfile: stripped) {
            // the manifest stays the first entry, JarInputStream based readers don't find it otherwise
            zipfileset(src: api, includes: 'META-INF/MANIFEST.MF')
            zipfileset(src: api, excludes: "META-INF/MANIFEST.MF,${excludes}" as String)
        }
        ant.move(file: stripped, tofile: api, overwrite: true)
    }
}

