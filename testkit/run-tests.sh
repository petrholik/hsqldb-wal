#!/usr/bin/env bash
# Copyright (c) 2026, Holik Labs s.r.o.
# All rights reserved.
#
# Redistribution and use in source and binary forms, with or without
# modification, are permitted provided that the following conditions are met:
#
# Redistributions of source code must retain the above copyright notice, this
# list of conditions and the following disclaimer.
#
# Redistributions in binary form must reproduce the above copyright notice,
# this list of conditions and the following disclaimer in the documentation
# and/or other materials provided with the distribution.
#
# Neither the name of Holik Labs s.r.o. nor the names of its contributors
# may be used to endorse or promote products derived from this software
# without specific prior written permission.
#
# THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
# AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
# IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
# ARE DISCLAIMED. IN NO EVENT SHALL HOLIK LABS S.R.O. OR CONTRIBUTORS BE
# LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
# CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
# SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
# INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
# CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
# ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
# POSSIBILITY OF SUCH DAMAGE.
#
# Builds HSQLDB and its tests, runs the test suites and fails on every failing
# test that testkit/ignored/<suite>.txt does not list: the failures of plain
# HSQLDB's own tests, ignored for now. Ignored tests that pass again are
# reported. testkit/ignored/flaky.txt lists the tests that fail only now and
# then; they count neither way. Exit status 1 means a failing test that is not ignored or a suite
# that did not finish. The Maven build runs this in its test phase, so a
# failing test stops the build and the release.
#
# usage: testkit/run-tests.sh [--update-ignored] [--coverage] [--suites a,b]
#   --suites           selfscripts,roundtrip,alltests,junit (default: all)
#   --update-ignored   ignore exactly the tests failing now
#   --coverage         record JaCoCo coverage, report in work/results/coverage.txt
#
# Needs a JDK 17+ (java, javac) and the JUnit 4.13.2 and Hamcrest 1.3 jars
# (JUNIT_JAR, HAMCREST_JAR; default ~/.m2/repository). --coverage needs
# JaCoCo 0.8.14 (agent, core, report) and ASM 9.9 in ~/.m2/repository.
# Output goes to testkit/work/ (not versioned).

set -u

ROOT=$(cd "$(dirname "$0")/.." && pwd)
KIT=$ROOT/testkit
WORK=$KIT/work
RESULTS=$WORK/results
M2=${M2_REPO:-$HOME/.m2/repository}
JUNIT_JAR=${JUNIT_JAR:-$M2/junit/junit/4.13.2/junit-4.13.2.jar}
HAMCREST_JAR=${HAMCREST_JAR:-$M2/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar}
JACOCO=$M2/org/jacoco
ASM=$M2/org/ow2/asm
SUITES="selfscripts roundtrip alltests junit"
UPDATE=0
COVERAGE=0

# name|URL properties of the round trip variants
ROUNDTRIP_VARIANTS="
memory-locks|
cached-locks|hsqldb.default_table_type=cached;hsqldb.cache_rows=100;hsqldb.cache_size=100
memory-mvcc|hsqldb.tx=mvcc
cached-mvcc|hsqldb.tx=mvcc;hsqldb.default_table_type=cached;hsqldb.cache_rows=100;hsqldb.cache_size=100
"

case "$(uname -s)" in
    MINGW* | MSYS* | CYGWIN*)
        SEP=';'
        native() { cygpath -m "$1"; }
        ;;
    *)
        SEP=':'
        native() { printf '%s' "$1"; }
        ;;
esac

while [ $# -gt 0 ]; do
    case "$1" in
        --update-ignored) UPDATE=1 ;;
        --coverage) COVERAGE=1 ;;
        --suites)
            shift
            SUITES=$(printf '%s' "${1:-}" | tr ',' ' ')
            ;;
        -h | --help)
            sed -n '2,16p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "unknown option: $1" >&2
            exit 2
            ;;
    esac
    shift
done

for suite in $SUITES; do
    case "$suite" in
        selfscripts | roundtrip | alltests | junit) ;;
        *)
            echo "unknown suite: $suite" >&2
            exit 2
            ;;
    esac
done

for jar in "$JUNIT_JAR" "$HAMCREST_JAR"; do
    if [ ! -f "$jar" ]; then
        echo "missing $jar" >&2
        echo "set JUNIT_JAR / HAMCREST_JAR, or fetch them with:" >&2
        echo "  mvn dependency:get -Dartifact=junit:junit:4.13.2" >&2
        exit 2
    fi
done

if [ $COVERAGE = 1 ]; then
    AGENT=$JACOCO/org.jacoco.agent/0.8.14/org.jacoco.agent-0.8.14-runtime.jar
    REPORT_CP=
    for jar in "$JACOCO/org.jacoco.core/0.8.14/org.jacoco.core-0.8.14.jar" \
        "$JACOCO/org.jacoco.report/0.8.14/org.jacoco.report-0.8.14.jar" \
        "$ASM/asm/9.9/asm-9.9.jar" \
        "$ASM/asm-commons/9.9/asm-commons-9.9.jar" \
        "$ASM/asm-tree/9.9/asm-tree-9.9.jar" "$AGENT"; do
        if [ ! -f "$jar" ]; then
            echo "missing $jar (needed for --coverage)" >&2
            exit 2
        fi
        [ "$jar" = "$AGENT" ] || REPORT_CP=$REPORT_CP$SEP$(native "$jar")
    done
fi

cd "$ROOT" || exit 2

LIB_CP=$(native "$ROOT/lib/javax.servlet-api-3.1.0.jar")$SEP$(native "$JUNIT_JAR")$SEP$(native "$HAMCREST_JAR")
CLASSES=$WORK/classes
TEST_CLASSES=$WORK/test-classes

# copies the non-Java files of a source tree next to the classes
copy_resources() {
    (cd "$1" && find . -type f ! -name '*.java' -print0 | tar --null -cf - -T -) |
        (cd "$2" && tar -xf -)
}

build() {
    echo "== build"
    rm -rf "$CLASSES" "$TEST_CLASSES"
    mkdir -p "$CLASSES" "$TEST_CLASSES" "$RESULTS"

    find src -name '*.java' |
        grep -v -e '/cmdline/' -e '/test/odbc/' -e 'SqlFileEmbedder' > "$WORK/main-sources.txt"
    javac --release 17 -nowarn -encoding UTF-8 -d "$(native "$CLASSES")" \
        -cp "$LIB_CP" @"$WORK/main-sources.txt" 2>&1 |
        grep -v -e '^Note:' -e 'warning' > "$WORK/javac-main.log"
    [ "${PIPESTATUS[0]}" = 0 ] || { cat "$WORK/javac-main.log" >&2; return 1; }
    copy_resources src "$CLASSES"

    { find test-src -name '*.java' |
        grep -v -e '/testbase/jtm/' -e '/util/preprocessor/' -e '/cmdline/'
      find testkit/src -name '*.java'; } > "$WORK/test-sources.txt"
    javac --release 17 -nowarn -encoding UTF-8 -d "$(native "$TEST_CLASSES")" \
        -cp "$(native "$CLASSES")$SEP$LIB_CP" @"$WORK/test-sources.txt" 2>&1 |
        grep -v -e '^Note:' -e 'warning' > "$WORK/javac-test.log"
    [ "${PIPESTATUS[0]}" = 0 ] || { cat "$WORK/javac-test.log" >&2; return 1; }
    copy_resources test-src "$TEST_CLASSES"
}

# runs java for one suite in its own fresh directory
#   run_java <suite> <exec name> <timeout> <java args...>
run_java() {
    local suite=$1 exec_name=$2 limit=$3
    shift 3
    local dir=$WORK/run/$suite
    local agent=()

    mkdir -p "$dir"
    # some legacy tests read testrun/hsqldb/*.txt relative to the working dir
    [ -d "$dir/testrun" ] || cp -r "$ROOT/testrun" "$dir/"
    if [ $COVERAGE = 1 ]; then
        agent=("-javaagent:$(native "$AGENT")=destfile=$(native "$WORK/coverage/$exec_name.exec"),includes=org.hsqldb.*,excludes=org.hsqldb.test.*:org.hsqldb.testkit.*")
    fi
    (cd "$dir" && timeout "$limit" java "${agent[@]}" \
        -Dhsqldb.method_class_names='org.hsqldb.test.*;org.hsqldb.auth.*;org.hsqldb.lib.*' \
        -Dhsqldb.test.dir="$(native "$dir/hsql")/" \
        -cp "$(native "$TEST_CLASSES")$SEP$(native "$CLASSES")$SEP$(native "$ROOT/testrun")$SEP$LIB_CP" \
        "$@")
}

run_suite() {
    local suite=$1 result=$RESULTS/$1.txt

    rm -rf "$WORK/run/$suite"
    rm -f "$result"
    mkdir -p "$WORK/run"
    echo "== $suite"

    case "$suite" in
        selfscripts)
            run_java selfscripts selfscripts 15m org.hsqldb.testkit.SelfScripts \
                "$(native "$ROOT/testrun/hsqldb")" . "$(native "$result.tmp")" \
                > "$WORK/run/selfscripts.log" 2>&1
            ;;
        roundtrip)
            local variant name props
            : > "$result.tmp"
            for variant in $ROUNDTRIP_VARIANTS; do
                name=${variant%%|*}
                props=${variant#*|}
                run_java "roundtrip/$name" "roundtrip-$name" 15m \
                    org.hsqldb.testkit.SelfScripts \
                    "$(native "$ROOT/testrun/hsqldb")" . \
                    "$(native "$WORK/run/roundtrip/$name.txt")" \
                    --roundtrip --name "$name" --props "$props" \
                    > "$WORK/run/roundtrip-$name.log" 2>&1
                if [ ! -f "$WORK/run/roundtrip/$name.txt" ]; then
                    echo "   variant $name did not finish, see $WORK/run/roundtrip-$name.log"
                    rm -f "$result.tmp"
                    break
                fi
                cat "$WORK/run/roundtrip/$name.txt" >> "$result.tmp"
            done
            ;;
        alltests)
            run_java alltests alltests 20m org.hsqldb.testkit.JUnitMain \
                "$(native "$result.tmp")" org.hsqldb.test.AllTests \
                > "$WORK/run/alltests.log" 2>&1
            ;;
        junit)
            local tests
            tests=$(cd test-src && find . -name '*Test.java' |
                grep -v -e '^\./org/hsqldb/testbase/' -e '^\./org/hsqldb/jdbc/testbase/' \
                    -e '/testbase/jtm/' -e '/util/preprocessor/' -e '/cmdline/' |
                sed -e 's|^\./||' -e 's|\.java$||' -e 's|/|.|g' | LC_ALL=C sort)
            # shellcheck disable=SC2086
            run_java junit junit 30m org.hsqldb.testkit.JUnitMain \
                "$(native "$result.tmp")" $tests \
                > "$WORK/run/junit.log" 2>&1
            ;;
    esac

    if [ -f "$result.tmp" ]; then
        # Java writes CRLF on Windows, the ignored lists have LF
        tr -d '\r' < "$result.tmp" | LC_ALL=C sort > "$result"
        rm -f "$result.tmp"
        echo "   failures: $(wc -l < "$result")   (log: testkit/work/run/$suite*.log)"
    else
        echo "   DID NOT FINISH (crash or timeout), see testkit/work/run/$suite*.log"
    fi
}

# prints the message and the start of the stack trace of a failed JUnit test
# (class#method) from the log of the suite
print_failure() {
    local log=$1 test=$2
    local class=${test%#*} method=${test#*#}

    awk -v head=") $method($class)" '
        /^[0-9]+\) / { show = index($0, head) > 0; lines = 0 }
        show && lines < 25 { print "        " $0; lines++ }
    ' "$log"
}

# prints the failures not ignored and the ignored tests that pass; returns 1
# when a test fails that is not ignored
compare_suite() {
    local suite=$1 result=$RESULTS/$1.txt ignored=$KIT/ignored/$1.txt
    local flaky=$KIT/ignored/flaky.txt
    local filter=(cat)

    if [ ! -f "$result" ]; then
        echo "$suite: no result (suite did not finish)"
        return 1
    fi

    if [ $UPDATE = 1 ]; then
        mkdir -p "$KIT/ignored"
        cp "$result" "$ignored"
        echo "$suite: $(wc -l < "$result") failing tests ignored"
        return 0
    fi

    if [ ! -f "$ignored" ]; then
        echo "$suite: no list of ignored tests yet, run with --update-ignored"
        return 1
    fi

    if [ -f "$flaky" ] && [ -s "$flaky" ]; then
        filter=(grep -v -x -F -f "$flaky")
    fi

    local new fixed
    new=$(LC_ALL=C comm -13 "$ignored" "$result" | "${filter[@]}")
    fixed=$(LC_ALL=C comm -23 "$ignored" "$result" | "${filter[@]}")

    if [ -z "$new" ] && [ -z "$fixed" ]; then
        echo "$suite: passed ($(wc -l < "$ignored") failing tests ignored)"
        return 0
    fi

    if [ -n "$fixed" ]; then
        echo "$suite: ignored but passing, drop them from testkit/ignored/$suite.txt ($(printf '%s\n' "$fixed" | wc -l)):"
        printf '%s\n' "$fixed" | sed 's/^/    /'
    fi

    if [ -n "$new" ]; then
        echo "$suite: FAILURES ($(printf '%s\n' "$new" | wc -l)):"
        printf '%s\n' "$new" | sed 's/^/    /'

        # the CI log has no other way to the reason of a failure
        case "$suite" in
            junit | alltests)
                printf '%s\n' "$new" | while read -r test; do
                    print_failure "$WORK/run/$suite.log" "$test"
                done
                ;;
        esac

        return 1
    fi

    return 0
}

mkdir -p "$WORK"
build || { echo "build failed" >&2; exit 2; }

if [ $COVERAGE = 1 ]; then
    rm -rf "$WORK/coverage"
    mkdir -p "$WORK/coverage"
fi

for suite in $SUITES; do
    run_suite "$suite"
done

echo
echo "== failures not ignored"
status=0
for suite in $SUITES; do
    compare_suite "$suite" || status=1
done

if [ $COVERAGE = 1 ]; then
    execs=()
    for f in "$WORK"/coverage/*.exec; do
        [ -f "$f" ] && execs+=("$(native "$f")")
    done
    java -cp "${REPORT_CP#"$SEP"}" "$(native "$KIT/Coverage.java")" \
        "$(native "$CLASSES")" "${execs[@]}" > "$RESULTS/coverage.txt" 2>&1
    echo
    echo "coverage: testkit/work/results/coverage.txt"
    head -8 "$RESULTS/coverage.txt"
fi

exit $status
