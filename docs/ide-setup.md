<!-- omit in toc -->
# IDE Setup

- [IntelliJ Idea setup](#intellij-idea-setup)
  - [Code Development](#code-development)
  - [Running the API Mediation Layer](#running-the-api-mediation-layer)
- [Visual Studio Code setup](#visual-studio-code-setup)

## IntelliJ Idea setup

Guidelines relevant for development of the API Mediation Layer in the IntelliJ IDEA.

Be aware that Idea contains
[a bug since 2023.1.4](https://youtrack.jetbrains.com/issue/IDEA-323055/Gradle-with-GraalVM-buildtools-plugin-fails-to-import-on-2023.2-EAP-5).
This bug break reading Gradle model, and it is not possible to load the project correctly. To avoid this issue it is
possible to disable parallel processing by setting `org.gradle.parallel` to `false` in the
[gradle.properties](../gradle.properties) file.

### Code Development

- Enable _Annotations processing_ if you haven't done so already (just go to settings and search for 'annotation')
- Install Lombok plugin. Go to the plugins in the setting and look for the lombok plugin.
- Make sure that the Project SDK is set to JDK 17 ([IBM Semeru Runtime](https://developer.ibm.com/languages/java/semeru-runtimes/downloads/)) and the Language level is also set to 17 (or SDK default)
- Gradle JVM should be set to the Project SDK as well. To set it go to the Settings->Build,Execution,Deployment->Build Tools->Gradle

### Running the API Mediation Layer

API ML runs as a single service (modulith) with the main class `org.zowe.apiml.ApimlApplication`.

Supporting sample applications are:

1. `DiscoverableClientSampleApplication` - `discoverable-client` (`config/local/discoverable-client.yml`)
2. `SpringEnablerSampleApplication` - `onboarding-enabler-spring-sample-app`
3. `MockServicesApplication` - `mock-services` (`config/local/mock-services.yml`)

The API ML configuration file is `config/local/apiml-service.yml`. The `apiml` module also has an IDE run configuration in `.run/ApimlApplication.run.xml`.

- If you plan on using the [Dummy Authentication Provider](https://docs.zowe.org/stable/extend/extend-apiml/authentication-for-apiml-services/#dummy-authentication-provider) open the `config/local/apiml-service.yml` file and update `apiml.security.auth.provider:` to have value `dummy`

#### If using IDEA Ultimate Edition 2023

- Go to 'Services', it is available via alt+8 or on the bottom line of the IDEA.

1. Right click the `ApimlApplication` service and select 'Edit Configuration' (or press Shift + F4 while the service is selected)
2. To resolve issues with reflection in Java 9 or later, add following JVM parameters (Alt + E or click on Modify options > VM Options)
   ```
   --add-opens=java.base/java.lang=ALL-UNNAMED
   --add-opens=java.base/java.lang.invoke=ALL-UNNAMED
   --add-opens=java.base/java.nio.channels.spi=ALL-UNNAMED
   --add-opens=java.base/java.util=ALL-UNNAMED
   --add-opens=java.base/java.util.concurrent=ALL-UNNAMED
   --add-opens=java.base/javax.net.ssl=ALL-UNNAMED
   --add-opens=java.management/com.sun.jmx.mbeanserver=ALL-UNNAMED
   ```
3. Check that there are no set Environment variables (if you do not see the field you can press Alt + E or click on Modify options and select the Environment variables option from the list)
5. Then in the 'Override configuration properties' section (Alt + P or select it from the Modify options list again) add a new parameter `spring.config.additional-location` and its value `file:./config/local/apiml-service.yml`
6. Check that you are shortening the command line (Modify options -> Java -> Shorten command line) and in the new field select JAR manifest.
7. Run the service

#### If using IDEA Community Edition

1. Run -> Edit configurations...
2. Create New (Ctrl + N or Cmd + N) -> Application
3. Choose main class `org.zowe.apiml.ApimlApplication`
4. Add Environment variable `spring.config.additional-location` and its value `file:./config/local/apiml-service.yml`
5. Run the service (Run -> Run...)

The same approach works for `mock-services` and `discoverable-client` using their configuration files in `config/local/`.

## Visual Studio Code setup

You can use Visual Studio Code to develop and debug.

**Follow these steps:**

1. Install the [Java Extension Pack](https://marketplace.visualstudio.com/items?itemName=vscjava.vscode-java-pack), [Spring Boot Extension Pack](https://marketplace.visualstudio.com/items?itemName=Pivotal.vscode-boot-dev-pack) and [Lombok Annotations Support for VS Code](https://marketplace.visualstudio.com/items?itemName=GabrielBB.vscode-lombok) extensions.
2. Run `gradlew eclipse` to generate the build information.
3. Add the following definition to the `launch.json` file in the workspace:

    ```json
    {
        "type": "java",
        "name": "Launch ApimlApplication",
        "request": "launch",
        "mainClass": "org.zowe.apiml.ApimlApplication",
        "projectName": "apiml",
        "vmArgs": [
            "-Dspring.config.additional-location=file:../config/local/apiml-service.yml",
            "--apiml.security.ssl.verifySslCertificatesOfServices=true"
        ]
    }
    ```

4. Launch API ML in debug mode. Then attach the debugger or start it directly with the configuration above.
5. To debug unit tests, use the shortcuts that are created by the Java Test Runner extension.
