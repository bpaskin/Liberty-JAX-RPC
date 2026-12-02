# NOTE:  THIS IS NOT A SUPPORTED FEATURE BY IBM.  IBM SUPPORT WILL NOT HELP YOU. 

# JAX-RPC 1.1 for WebSphere Liberty

This project supplies the Eclipse XML RPC 1.1.6 reference implementation as a custom Liberty user feature. It supports outbound JAX-RPC calls and servlet-based SOAP 1.1 endpoints. The Maven group, Liberty bundle and integration code use `com.ibm.jaxrpc`. Applications use the standard `javax.xml.rpc` and `javax.xml.soap` APIs. [Eclipse XML RPC reference implementation](https://github.com/eclipse-ee4j/jax-rpc-ri)

## Choose a feature

| Liberty platform | Servlet | Minimum Java | Feature in `server.xml` | Archive |
| --- | --- | --- | --- | --- |
| Standalone Servlet 3.0 on WebSphere Liberty | 3.0 | 8 | `usr:jaxrpc-1.1` | `target/jaxrpc-1.1.esa` |
| Java EE 7 | 3.1 | 8 | `usr:jaxrpc-1.1` | `target/jaxrpc-1.1.esa` |
| Java EE 8 or Jakarta EE 8 | 4.0 | 8 | `usr:jaxrpc-1.1` | `target/jaxrpc-1.1.esa` |
| Jakarta EE 9.1 | 5.0 | 8 | `usr:jaxrpcJakarta-1.1` | `target/jaxrpcJakarta-1.1.esa` |
| Jakarta EE 10 | 6.0 | 11 | `usr:jaxrpcJakarta-1.1` | `target/jaxrpcJakarta-1.1.esa` |
| Jakarta EE 11 | 6.1 | 17 | `usr:jaxrpcJakarta-1.1` | `target/jaxrpcJakarta-1.1.esa` |

Enable the platform or Servlet feature appropriate for the application alongside the matching JAX-RPC feature. Both archives can be installed into a shared Liberty user directory. Enable one variant per server. The Java minimums and supported platforms also depend on the Liberty release. [Liberty 26.0.0.6 Java and Jakarta EE compatibility](https://www.openliberty.io/docs/26.0.0.6/jakarta-ee.html)

## Build

Use Maven 3.9 with JDK 17 or later to run the build and Eclipse Transformer. The runtime bundle uses Java 8 bytecode.

```sh
cd /Users/bpaskinus.ibm.com/Downloads/github/liberty-jaxrpc
mvn clean package
```

The build produces the two base JAX-RPC archives and the two optional JSR-109 companion archives. It also packages all four ESAs and the installer in `target/liberty-jaxrpc-1.1.0-distribution.zip`. It compiles the companions against the Liberty SPI in `/Applications/IBM/wlp`. Use `-Dliberty.install.dir=/path/to/wlp` to select another Liberty installation. To build just the base archives and preparation tools without a Liberty installation, use `mvn -P '!jsr109-runtime' clean package`.

The build binds the JAX-RPC runtime's SOAP factories to its bundled SAAJ implementation so it can run on Java EE servers that also enable JAX-WS. The Jakarta build converts the servlet references in the runtime and preserves the JAX-RPC API, SOAP encoding and WSDL contract. [Eclipse Transformer](https://github.com/eclipse-transformer/transformer)

## Install into the local Liberty user directory

Run the installer from a built checkout, or extract the distribution ZIP and run `./install-features.sh` from its extracted directory. The installer installs all four features without prompting. It copies the OSGi bundle JARs into `extension/lib` and the feature manifests into `extension/lib/features`. Its default location is `$WLP_USER_DIR/extension/lib`, or `/Applications/IBM/usr/extension/lib` when `WLP_USER_DIR` is unset. Use `--extension-lib` with the full extension library path to select a custom location. [IBM Liberty product extensions](https://www.ibm.com/docs/en/was-liberty/nd?topic=liberty-product-extension)

```sh
# Install both feature pairs into the local Liberty user directory.
./scripts/install-features.sh

# Install all four features into an alternate extension.
./scripts/install-features.sh --extension-lib /path/to/extension/lib
```

After installation, enable the matching features in the server's `server.xml`.

For a base-only build, install its ESA manually. From the project directory, set `feature` to the archive name without its `.esa` suffix. This example installs the Jakarta base feature. [IBM Liberty feature packaging and installation](https://www.ibm.com/docs/en/was-liberty/nd?topic=liberty-packaging-installing-features)

```sh
feature=jaxrpcJakarta-1.1
extension=/Applications/IBM/usr/extension/lib
archive="target/$feature.esa"

mkdir -p "$extension/features"
unzip -o -j "$archive" 'com.ibm.jaxrpc*.jar' -d "$extension"
unzip -p "$archive" OSGI-INF/SUBSYSTEM.MF > "$extension/features/com.ibm.jaxrpc.$feature.mf"
```

For example, add the following entries to the `featureManager` in the selected Jakarta EE 11 server's `server.xml` under `/Applications/IBM/usr/servers`, then start or restart that server.

```xml
<featureManager>
    <feature>jakartaee-11.0</feature>
    <feature>usr:jaxrpcJakarta-1.1</feature>
</featureManager>
```

If you installed version 1.0.0, remove its `io.github.libertyjaxrpc.jaxrpc-1.1.mf` and `io.github.libertyjaxrpc.runtime_1.0.0.jar` from the extension before installing the renamed archive. Continue to use `usr:jaxrpc-1.1` on those legacy servers.

## Build and deploy a WAR

Compile application code against `jakarta.xml.rpc:jakarta.xml.rpc-api:1.1.3` with Maven scope `provided`. This version exposes `javax.xml.rpc`. Applications using generated Eclipse RI stubs and ties can also use `com.sun.xml.rpc:jaxrpc-impl:1.1.6` with scope `provided`. Use the feature-provided copies of those libraries at runtime.

Give WARs that reference RI-specific classes access to the feature's third-party packages.

```xml
<webApplication id="legacySoap" location="legacy-soap.war" contextRoot="/legacy-soap">
    <classloader apiTypeVisibility="+third-party"/>
</webApplication>
```

Use the RI tool staged by Maven to generate the service ties, the `WEB-INF/jaxrpc-ri-runtime.xml` descriptor, and the servlet and listener registrations. The example under `src/sample/echo` shows the endpoint interface, implementation and `WEB-INF/jaxrpc-ri.xml` input. Generate on a JDK version supported by the deployment server. For Java 8 deployments, use the Java 8 JDK and add its compiler JAR to the tool classpath. [Oracle JAX-RPC generation tools](https://docs.oracle.com/cd/E17802_01/webservices/webservices/docs/1.6/jaxrpc/jaxrpc-tools.html)

```sh
# For a Java 8 deployment, point JAVA_HOME at a Java 8 JDK and run this form.
"$JAVA_HOME/bin/java" -cp "target/tools/*:$JAVA_HOME/lib/tools.jar" \
    com.sun.xml.rpc.tools.wsdeploy.Main -o target/legacy-soap.war path/to/input.war
```

## Migrate a WAR to Jakarta Servlet

For Jakarta EE 9.1 or later, deploy a WAR whose Servlet references and descriptors use Jakarta Servlet. To migrate a WAR that uses `javax.servlet`, run the Eclipse Transformer staged by Maven with JDK 17 or later.

```sh
java -cp 'target/transformer/*:target/transformer/libs/*' \
    org.eclipse.transformer.cli.TransformerCLI target/legacy-soap.war target/jakarta-soap.war \
    --widen --renames src/main/transform/servlet-renames.properties \
    --text src/main/transform/war-text.properties
```

These rules update Servlet bytecode references and Servlet 3.0, 3.1 or 4.0 deployment descriptors. Other application dependencies may need their own Jakarta migration.

## Deploy a JSR-109 WAR directly

After installation, enable the JAX-RPC feature and its companion for the target Servlet namespace.

| Liberty platform | Base feature and archive | Companion feature and archive |
| --- | --- | --- |
| Servlet 3.0, Java EE 7, Java EE 8, Jakarta EE 8 | `usr:jaxrpc-1.1` / `target/jaxrpc-1.1.esa` | `usr:jsr109-1.1` / `target/jsr109-1.1.esa` |
| Jakarta EE 9.1 through 11 | `usr:jaxrpcJakarta-1.1` / `target/jaxrpcJakarta-1.1.esa` | `usr:jsr109Jakarta-1.1` / `target/jsr109Jakarta-1.1.esa` |

For example, enable both Jakarta features in a Jakarta EE 11 server.

```xml
<featureManager>
    <feature>jakartaee-11.0</feature>
    <feature>usr:jaxrpcJakarta-1.1</feature>
    <feature>usr:jsr109Jakarta-1.1</feature>
</featureManager>
```

Start Liberty with a JDK supported by the selected platform and deploy the WAR using the `webApplication` classloader configuration above. The companion reads `WEB-INF/webservices.xml`, the packaged WSDL and mappings, and `WEB-INF/web.xml`. It generates and loads Eclipse RI server bindings through Liberty's application overlay. It keeps the deployed WAR intact and regenerates the bindings when the WAR changes. Liberty can refresh the application once when it first detects the generated files. The compiler runs in an isolated JVM using the server JDK and libraries from the enabled features.

This workflow supports servlet endpoints in standalone WARs with a `WEB-INF/classes` directory. Each service description needs a JAX-RPC mapping file. Each endpoint needs a distinct `servlet-link` and an exact URL mapping in `web.xml`. The WAR's Servlet references must match the server's Servlet namespace. EJB endpoints and JNDI `service-ref` injection are outside this workflow.

The Echo fixture in `src/sample/echo/jsr109` maps the WSDL operation `reflect` to the Java method `echo`. Its runtime smoke test sends the WAR with the JSR-109 descriptors and verifies the WSDL, SOAP response, and header emitted by the configured handler.

```sh
./scripts/smoke-test.sh /Applications/IBM/wlp jakartaee-11.0 jsr109-runtime
```

## Precompile a JSR-109 WAR for the base feature

For a server running just the base JAX-RPC feature, run the bundled adapter directly to generate the RI bindings from the packaged WSDL and mappings. Use a JDK supported by the deployment server. On Java 8, append `:$JAVA_HOME/lib/tools.jar` to the classpath.

```sh
"$JAVA_HOME/bin/java" -cp 'target/tools/*' com.ibm.jaxrpc.build.jsr109.Jsr109War \
    path/to/legacy.war target/legacy-ri.war
```

Deploy the generated RI WAR with the matching base feature and classloader configuration. Apply the [Jakarta Servlet migration](#migrate-a-war-to-jakarta-servlet) if the output still uses `javax.servlet` and the target server uses Jakarta Servlet.

## Run the Echo sample

The sample configuration at `src/sample/server.xml` enables Servlet 6.1 and `usr:jaxrpcJakarta-1.1`. Use Java 17 or later and install `jaxrpcJakarta-1.1.esa` as shown above.

Run `./scripts/smoke-test.sh /Applications/IBM/wlp servlet-6.1` to build the sample WAR. Set `run_dir` to the path printed by the smoke test. These commands create a server named `jaxrpc-sample` using the local Liberty installation.

```sh
run_dir=/path/printed/by/the/smoke/test
sample_server=/Applications/IBM/usr/servers/jaxrpc-sample
mkdir -p "$sample_server/apps"
cp src/sample/server.xml "$sample_server/"
cp "$run_dir/usr/servers/jaxrpc-it/apps/echo.war" "$sample_server/apps/"
/Applications/IBM/wlp/bin/server start jaxrpc-sample
```

After you start the sample server, its WSDL is at `http://127.0.0.1:9080/echo-test/echo?WSDL`. The built-in client at `http://127.0.0.1:9080/echo-test/client` invokes the SOAP endpoint and returns `echo: Liberty`.

## Run the Servlet 3.0 temperature sample

The example under `src/sample/servlet30` uses the WebSphere Liberty `servlet-3.0` feature, `usr:jaxrpc-1.1`, and `usr:jsr109-1.1`. Its Servlet 3.0 `web.xml` declares the endpoint and a client servlet. The JSR-109 mapping binds the WSDL operation `toFahrenheit` to the Java method `fahrenheit`. [WebSphere Liberty Servlet 3.0 feature](https://www.ibm.com/docs/en/was-liberty/base?topic=features-java-servlets-30)

Build the project and run the sample on an isolated Liberty server with the Java 8 JDK. The test deploys the WAR with its original descriptors, fetches the WSDL, sends the SOAP request, and invokes the same operation through the client servlet. Both calls convert 20 °C to 68 °F.

```sh
JAVA_HOME=/Library/Java/JavaVirtualMachines/ibm-semeru-open-8.jdk/Contents/Home \
    ./scripts/smoke-test.sh /Applications/IBM/wlp servlet-3.0
```

For a standalone server, install the two legacy user feature archives shown above. Use `src/sample/servlet30/server.xml` and copy `usr/servers/jaxrpc-it/apps/temperature.war` from the directory printed by the smoke test into that server's `apps` directory. Start the server with the Java 8 JDK. Its client is available at `http://127.0.0.1:9080/servlet30/client`.

```sh
curl -fsS 'http://127.0.0.1:9080/servlet30/temperature?WSDL'
curl -fsS -H 'Content-Type: text/xml; charset=UTF-8' -H 'SOAPAction: ""' \
    --data-binary @src/sample/servlet30/request.xml http://127.0.0.1:9080/servlet30/temperature
```

## Smoke test

Run the test for the selected Liberty platform using a suitable JDK.

```sh
./scripts/smoke-test.sh /Applications/IBM/wlp jakartaee-11.0
```

Set `JAVA_HOME` for WAR generation, `LIBERTY_JAVA_HOME` to override the Liberty JVM, and `TRANSFORMER_JAVA_HOME` to override the Jakarta converter JVM. For example, use the local Java 8 JDK with the legacy feature.

```sh
JAVA_HOME=/Library/Java/JavaVirtualMachines/ibm-semeru-open-8.jdk/Contents/Home \
    ./scripts/smoke-test.sh /Applications/IBM/wlp javaee-7.0
```

The test installs the selected archive into a temporary Liberty user directory, deploys a WAR that uses the feature's runtime, and checks its RPC/encoded WSDL, the servlet lifecycle, a raw SOAP 1.1 request and a WSDL-driven JAX-RPC call. It uses a loopback port and stops the server on exit.
