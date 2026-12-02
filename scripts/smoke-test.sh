#!/bin/sh
#
# Build and deploy a sample on an isolated Liberty server.
# Run ./scripts/smoke-test.sh [LIBERTY_HOME] [PLATFORM] [ri|jsr109|jsr109-runtime].
# Defaults are /Applications/IBM/wlp, servlet-4.0, and RI deployment.
# The servlet-3.0 platform runs the Temperature sample with runtime JSR-109.
# Build the feature archives and tools with mvn clean package before running.
set -eu

# Resolve the caller's Liberty path before switching to the project directory.
liberty_home=$(CDPATH= cd -- "${1:-/Applications/IBM/wlp}" && pwd)
project_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$project_dir"
sample_dir=src/sample

launcher="$liberty_home/bin/tools/ws-server.jar"
# Map the Servlet namespace on the selected platform to its feature archive.
platform=${2:-servlet-4.0}
case "$platform" in
    servlet-3.0|servlet-3.1|servlet-4.0|javaee-7.0|javaee-8.0|jakartaee-8.0)
        short_name=jaxrpc-1.1
        companion=jsr109-1.1
        ;;
    servlet-5.0|servlet-6.0|servlet-6.1|jakartaee-9.1|jakartaee-10.0|jakartaee-11.0)
        short_name=jaxrpcJakarta-1.1
        companion=jsr109Jakarta-1.1
        ;;
    *)
        printf 'Unsupported test platform %s\n' "$platform" >&2
        exit 1
        ;;
esac
# Select the source, descriptors and expected result for the chosen sample.
if [ "$platform" = servlet-3.0 ]; then
    deployment=${3:-jsr109-runtime}
    if [ "$deployment" != jsr109-runtime ]; then
        printf 'The Servlet 3.0 sample uses jsr109-runtime.\n' >&2
        exit 1
    fi
    app_name=temperature
    context_root=servlet30
    descriptor_dir="$sample_dir/servlet30"
    source_dir="$descriptor_dir/src"
    server_config="$descriptor_dir/server.xml"
    operation=toFahrenheit
    soap_result='>68.0</fahrenheit>'
    client_result=68.0
else
    deployment=${3:-ri}
    app_name=echo
    context_root=echo-test
    source_dir="$sample_dir/echo/src"
    server_config="$sample_dir/server.xml"
    operation=reflect
    soap_result='echo: SOAP'
    client_result='echo: Liberty'
    case "$deployment" in
        ri) descriptor_dir="$sample_dir/echo" ;;
        jsr109|jsr109-runtime) descriptor_dir="$sample_dir/echo/jsr109" ;;
        *)
            printf 'Unsupported sample deployment %s\n' "$deployment" >&2
            exit 1
            ;;
    esac
fi
esa="target/$short_name.esa"
# JAVA_HOME drives compilation and RI generation. LIBERTY_JAVA_HOME may point
# at a separate runtime. TRANSFORMER_JAVA_HOME selects the Jakarta migration JVM.
java_bin=java
javac_bin=javac
jar_bin=jar
if [ -n "${JAVA_HOME:-}" ]; then
    java_bin="$JAVA_HOME/bin/java"
    javac_bin="$JAVA_HOME/bin/javac"
    jar_bin="$JAVA_HOME/bin/jar"
fi

server_java="$java_bin"
if [ -n "${LIBERTY_JAVA_HOME:-}" ]; then
    server_java="$LIBERTY_JAVA_HOME/bin/java"
fi

if [ ! -f "$launcher" ]; then
    printf 'Liberty launcher is missing at %s\n' "$launcher" >&2
    exit 1
fi
if [ ! -f "$esa" ] || [ ! -d target/tools ]; then
    printf 'Run mvn clean package before running the smoke test.\n' >&2
    exit 1
fi

# Keep the WAR, extension, configuration and logs under a unique test directory.
run_dir=$(mktemp -d "$project_dir/target/smoke.XXXXXX")
user_dir="$run_dir/usr"
output_dir="$run_dir/output"
server_dir="$user_dir/servers/jaxrpc-it"
extension="$user_dir/extension/lib"
input="$run_dir/input/WEB-INF"
log="$output_dir/jaxrpc-it/logs/messages.log"
server_pid=

# Shut down the test server on exit and retain artifacts for inspection.
cleanup() {
    status=$?
    if [ -n "$server_pid" ]; then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" 2>/dev/null || true
    fi
    if [ "$status" -ne 0 ]; then
        printf 'Smoke test failed. See %s\n' "$run_dir" >&2
        if [ -f "$run_dir/console.log" ]; then
            tail -n 40 "$run_dir/console.log" >&2
        fi
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

mkdir -p "$server_dir/apps" "$extension/features" "$input/classes" "$run_dir/wsdeploy"
app_war="$server_dir/apps/$app_name.war"
war="$app_war"
if [ "$short_name" = jaxrpcJakarta-1.1 ]; then
    war="$run_dir/javaee-$app_name.war"
fi
# Exercise the full installer for runtime JSR-109. The base-only modes
# install just the JAX-RPC archive in the isolated user extension.
enabled_companion=
if [ "$deployment" = jsr109-runtime ]; then
    ./scripts/install-features.sh --extension-lib "$extension"
    if [ "$app_name" = echo ]; then
        enabled_companion="$companion"
    fi
else
    bundle=$(unzip -Z1 "$esa" | awk '/^com[.]ibm[.]jaxrpc([.]jakarta)?_.*[.]jar$/ { print }')
    unzip -p "$esa" "$bundle" > "$extension/$bundle"
    unzip -p "$esa" OSGI-INF/SUBSYSTEM.MF > "$extension/features/com.ibm.jaxrpc.$short_name.mf"
fi
# Use an ephemeral HTTP port and disable inbound JMS ports on full EE profiles
# so the test can run alongside other servers.
messaging_endpoint=
case "$platform" in
    *ee-*) messaging_endpoint='<wasJmsEndpoint id="InboundJmsEndpoint" wasJmsPort="-1" wasJmsSSLPort="-1"/>' ;;
esac
awk -v platform="$platform" -v feature="$short_name" -v companion="$enabled_companion" -v messaging="$messaging_endpoint" '
    {
        sub(/<feature>servlet-6[.]1<\/feature>/, "<feature>" platform "</feature>")
        sub(/<feature>usr:jaxrpcJakarta-1[.]1<\/feature>/, "<feature>usr:" feature "</feature>")
        sub(/httpPort="9080"/, "httpPort=\"0\"")
        sub(/host="[*]"/, "host=\"127.0.0.1\"")
        if (/<\/featureManager>/ && companion != "") print "        <feature>usr:" companion "</feature>"
        print
    }
    /<\/featureManager>/ && messaging != "" { print "    " messaging }
' "$server_config" > "$server_dir/server.xml"
cp -R "$descriptor_dir"/WEB-INF/. "$input/"

# Compile the fixture for Java 8. The Java 8 JDK also exposes javac to the RI
# through tools.jar. The JSR-109 fixture adds a handler to verify its descriptors.
tool_classpath='target/tools/*'
set --
case $("$javac_bin" -version 2>&1) in
    "javac 1.8."*)
        tool_classpath="$tool_classpath:${JAVA_HOME:?Set JAVA_HOME to the Java 8 JDK}/lib/tools.jar"
        ;;
    *) set -- --release 8 -Xlint:-options ;;
esac
compile_classpath="$tool_classpath"
if [ "$platform" = servlet-3.0 ]; then
    # Prefer Liberty's Servlet 3.0 API over the newer API staged with the RI tools.
    for servlet_api in "$liberty_home"/dev/api/spec/com.ibm.websphere.javaee.servlet.3.0_*.jar; do
        if [ ! -f "$servlet_api" ]; then
            printf 'The Servlet 3.0 API is missing from %s.\n' "$liberty_home" >&2
            exit 1
        fi
        compile_classpath="$servlet_api:$tool_classpath"
        break
    done
elif [ "$deployment" != ri ]; then
    set -- "$@" "$descriptor_dir"/src/com/ibm/example/jaxrs/*.java
fi
"$javac_bin" "$@" -cp "$compile_classpath" -d "$input/classes" "$source_dir"/com/ibm/example/jaxrs/*.java
"$jar_bin" cf "$run_dir/input.war" -C "$run_dir/input" .
# Only the precompiled test modes prepare RI bindings before deployment.
case "$deployment" in
    jsr109-runtime)
        cp "$run_dir/input.war" "$war"
        ;;
    jsr109)
        "$java_bin" -cp "$tool_classpath" com.ibm.jaxrpc.build.jsr109.Jsr109War \
            "$run_dir/input.war" "$war"
        ;;
    ri)
        "$java_bin" -cp "$tool_classpath" com.sun.xml.rpc.tools.wsdeploy.Main \
            -tmpdir "$run_dir/wsdeploy" -o "$war" "$run_dir/input.war"
        ;;
esac
# The sample sources use javax.servlet. For a Jakarta container, migrate the
# sample bytecode and deployment descriptors with Eclipse Transformer on JDK 17+.
if [ "$short_name" = jaxrpcJakarta-1.1 ]; then
    transformer_java="$java_bin"
    if [ -n "${TRANSFORMER_JAVA_HOME:-}" ]; then
        transformer_java="$TRANSFORMER_JAVA_HOME/bin/java"
    fi
    rules=src/main/transform
    "$transformer_java" -cp 'target/transformer/*:target/transformer/libs/*' \
        org.eclipse.transformer.cli.TransformerCLI "$war" "$app_war" \
        --widen --renames "$rules/servlet-renames.properties" --text "$rules/war-text.properties"
fi
# Prove the WAR uses the Liberty extension for its JAX-RPC classes.
"$jar_bin" tf "$app_war" > "$run_dir/war-entries.txt"
if [ "$deployment" = jsr109-runtime ]; then
    grep -Fxq 'WEB-INF/webservices.xml' "$run_dir/war-entries.txt"
    if grep -Eq 'jaxrpc-ri-runtime[.]xml|_LibertyJsr109.*[.]class' "$run_dir/war-entries.txt"; then
        printf 'The source WAR already contains generated RI bindings.\n' >&2
        exit 1
    fi
    war_checksum=$(cksum < "$app_war")
else
    grep -Fxq 'WEB-INF/jaxrpc-ri-runtime.xml' "$run_dir/war-entries.txt"
fi
if grep -q '^WEB-INF/lib/.*[.]jar$' "$run_dir/war-entries.txt"; then
    printf 'Unexpected dependency JAR inside the sample WAR.\n' >&2
    exit 1
fi

# Launch the installed kernel with isolated directories, bypassing its server.env.
# Recent modular JDKs require this opening for Liberty's Aries JNDI shutdown.
set --
case $("$server_java" -version 2>&1) in
    *'version "1.8.'*) ;;
    *) set -- --add-opens=java.naming/com.sun.naming.internal=ALL-UNNAMED ;;
esac
WLP_USER_DIR="$user_dir" WLP_OUTPUT_DIR="$output_dir" \
    ltpa_keys_password="$(uuidgen)" \
    "$server_java" "$@" -Duser.language=en -Duser.country=US -jar "$launcher" jaxrpc-it \
    > "$run_dir/console.log" 2>&1 &
server_pid=$!

# Wait for Liberty's ready message, then read the assigned HTTP port from its log.
attempt=0
until [ -f "$log" ] && grep -q 'CWWKF0011I' "$log" && grep -Fq "CWWKZ0001I: Application $app_name started" "$log"; do
    if ! kill -0 "$server_pid" 2>/dev/null || [ "$attempt" -ge 60 ]; then
        printf 'The test server did not start within 60 seconds.\n' >&2
        exit 1
    fi
    attempt=$((attempt + 1))
    sleep 1
done

port=$(sed -nE 's/.*CWWKO0219I: TCP Channel defaultHttpEndpoint .* port ([0-9]+)[.].*/\1/p' "$log")
if [ -z "$port" ]; then
    printf 'The test server did not open an HTTP port.\n' >&2
    exit 1
fi
# The first overlay write can trigger a Liberty application refresh.
if [ "$deployment" = jsr109-runtime ]; then
    grep -Fq "Prepared JSR-109 endpoints for $app_name.war" "$log"
    sleep 4
    test "$(grep -Fc "Prepared JSR-109 endpoints for $app_name.war" "$log")" -eq 1
fi

# Verify the published WSDL, invoke SOAP directly and through the JAX-RPC client,
# and check the handler response header when testing JSR-109 deployment.
base="http://127.0.0.1:$port/$context_root"
endpoint="$base/$app_name"
if [ "$platform" = servlet-3.0 ]; then
    grep -Eq 'CWWKF0012I: .*(\[|, )servlet-3[.]0(, |\])' "$log"
fi
curl --fail --silent --show-error --noproxy '*' --max-time 15 \
    --retry 4 --retry-all-errors --retry-delay 1 "$endpoint?WSDL" > "$run_dir/$app_name.wsdl"
grep -q 'use="encoded"' "$run_dir/$app_name.wsdl"
grep -Fq "$endpoint" "$run_dir/$app_name.wsdl"
if [ "$deployment" != ri ]; then
    grep -Fq "name=\"$operation\"" "$run_dir/$app_name.wsdl"
fi
curl --fail-with-body --silent --show-error --noproxy '*' --max-time 15 \
    -H 'Content-Type: text/xml; charset=UTF-8' -H 'SOAPAction: ""' \
    --data-binary "@$descriptor_dir/request.xml" "$endpoint" > "$run_dir/soap-response.xml"
grep -Fq "$soap_result" "$run_dir/soap-response.xml"
if [ "$app_name" = echo ] && [ "$deployment" != ri ]; then
    grep -Fq 'configured by webservices.xml' "$run_dir/soap-response.xml"
fi
curl --fail-with-body --silent --show-error --noproxy '*' --max-time 15 \
    "$base/client" > "$run_dir/client-response.txt"
test "$(cat "$run_dir/client-response.txt")" = "$client_result"
if [ "$deployment" = jsr109-runtime ]; then
    test "$war_checksum" = "$(cksum < "$app_war")"
fi
if [ "$app_name" = echo ] && [ "$deployment" = jsr109-runtime ]; then
    # Replace the WAR atomically with a new handler parameter. Poll for the
    # replacement's SOAP response to exercise regeneration and overlay reuse.
    mkdir -p "$run_dir/update/WEB-INF"
    sed 's/configured by webservices.xml/updated through webservices.xml/' \
        "$descriptor_dir/WEB-INF/webservices.xml" > "$run_dir/update/WEB-INF/webservices.xml"
    cp "$app_war" "$run_dir/updated.war"
    "$jar_bin" uf "$run_dir/updated.war" -C "$run_dir/update" WEB-INF/webservices.xml
    updated_checksum=$(cksum < "$run_dir/updated.war")
    mv "$run_dir/updated.war" "$app_war"
    attempt=0
    until curl --fail --silent --noproxy '*' --max-time 3 \
        -H 'Content-Type: text/xml; charset=UTF-8' -H 'SOAPAction: ""' \
        --data-binary "@$descriptor_dir/request.xml" "$endpoint" > "$run_dir/updated-soap.xml" &&
        grep -Fq 'updated through webservices.xml' "$run_dir/updated-soap.xml"; do
        if [ "$attempt" -ge 20 ]; then
            printf 'The updated WAR did not publish its new handler response.\n' >&2
            exit 1
        fi
        attempt=$((attempt + 1))
        sleep 1
    done
    test "$(grep -Fc "Prepared JSR-109 endpoints for $app_name.war" "$log")" -eq 2
    test "$updated_checksum" = "$(cksum < "$app_war")"
fi

printf 'PASS (%s, %s): Published RPC/encoded WSDL, verified the servlet lifecycle, and completed SOAP 1.1 and JAX-RPC client round trips.\n' "$platform" "$deployment"
printf 'Test artifacts and Liberty logs are under %s\n' "$run_dir"
