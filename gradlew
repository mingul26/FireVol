#!/bin/sh
#
# Gradle start up script for POSIX generated for Gradle 8.13
#

# Resolve APP_HOME
app_path=$0
while [ -h "$app_path" ] ; do
    ls=$( ls -ld "$app_path" )
    link=${ls#*' -> '}
    case $link in
      /*)   app_path=$link ;;
      *)    app_path=$( dirname "$app_path" )/$link ;;
    esac
done
APP_HOME=$( cd "$( dirname "$app_path" )" && pwd -P )

APP_NAME="Gradle"
APP_BASE_NAME=${0##*/}

DEFAULT_JVM_OPTS='"-Xmx64m" "-Xms64m"'
MAX_FD=maximum

warn() { echo "$*"; }
die()  { echo; echo "$*"; echo; exit 1; }

cygwin=false; darwin=false; msys=false; nonstop=false
case "$( uname )" in
  CYGWIN* ) cygwin=true  ;;
  Darwin*  ) darwin=true  ;;
  MSYS* | MINGW* ) msys=true ;;
  NONSTOP* ) nonstop=true ;;
esac

CLASSPATH=$APP_HOME/gradle/wrapper/gradle-wrapper.jar

# Determine JAVA_HOME — prefer Android Studio's bundled JDK on macOS
if [ -z "$JAVA_HOME" ] && [ "$darwin" = true ]; then
    AS_JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    if [ -x "$AS_JBR/bin/java" ]; then
        JAVA_HOME="$AS_JBR"
    fi
fi

if [ -n "$JAVA_HOME" ]; then
    if [ -x "$JAVA_HOME/jre/sh/java" ]; then
        JAVACMD=$JAVA_HOME/jre/sh/java
    else
        JAVACMD=$JAVA_HOME/bin/java
    fi
    if [ ! -x "$JAVACMD" ]; then
        die "ERROR: JAVA_HOME is set to an invalid directory: $JAVA_HOME"
    fi
else
    JAVACMD=java
    command -v java >/dev/null 2>&1 || die "ERROR: JAVA_HOME is not set and 'java' was not found in PATH."
fi

# Increase max file descriptors
if ! "$cygwin" && ! "$darwin" && ! "$nonstop"; then
    case $MAX_FD in
      max*) MAX_FD=$( ulimit -H -n ) || warn "Could not query max file descriptor limit" ;;
    esac
    case $MAX_FD in
      ''|soft) ;;
      *) ulimit -n "$MAX_FD" || warn "Could not set max file descriptor limit: $MAX_FD" ;;
    esac
fi

eval set -- $DEFAULT_JVM_OPTS $JAVA_OPTS $GRADLE_OPTS \
    "\"-Dorg.gradle.appname=$APP_BASE_NAME\"" \
    -classpath "\"$CLASSPATH\"" \
    org.gradle.wrapper.GradleWrapperMain "$@"

exec "$JAVACMD" "$@"
