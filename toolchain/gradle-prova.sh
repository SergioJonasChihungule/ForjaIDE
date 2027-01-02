#!/system/bin/sh
# Corre o Gradle com o Java do telemóvel, num ambiente Android. Uso: gradle-prova.sh pasta projeto tarefa...
# É o mesmo que a app faz em GradleTool.kt: mudou aqui, muda lá.
D=$1; P=$2; shift 2
export JAVA_HOME=$D/jdk TMPDIR=$D/tmp HOME=$D/casa GRADLE_USER_HOME=$D/casa/.gradle ANDROID_HOME=$D/sdk FORJA_BUILD=$D/saida/$(basename $P)
export LD_LIBRARY_PATH=$JAVA_HOME/lib:$JAVA_HOME/lib/server:$D/native
mkdir -p $TMPDIR $GRADLE_USER_HOME/init.d $FORJA_BUILD
A="-Xmx1536m -XX:MaxMetaspaceSize=768m -Xss4m -XX:+UseSerialGC -XX:-UsePerfData -XX:TieredStopAtLevel=1 -Djava.io.tmpdir=$TMPDIR -Duser.home=$HOME -Djdk.lang.Process.launchMechanism=VFORK -Djava.awt.headless=true -Dfile.encoding=UTF-8"
# sem `<<`: o shell do Android precisava de uma pasta temporária que pode não existir
{
  echo "org.gradle.jvmargs=$A"
  for x in org.gradle.vfs.watch=false org.gradle.native=false org.gradle.parallel=false org.gradle.workers.max=2 kotlin.compiler.execution.strategy=in-process "android.aapt2FromMavenOverride=$D/bin/aapt2"; do echo "$x"; done
} > $GRADLE_USER_HOME/gradle.properties
echo "def saida = System.getenv('FORJA_BUILD')
if (saida) gradle.beforeProject { p -> p.layout.buildDirectory.set(new File(saida, p.path == ':' ? 'raiz' : p.path.substring(1).replace(':', '/'))) }" > $GRADLE_USER_HOME/init.d/forja.gradle
L=$(ls $D/gradle/lib/gradle-launcher-*.jar $D/gradle/lib/gradle-gradle-cli-main-*.jar 2>/dev/null | head -1)
cd $P && exec $JAVA_HOME/bin/java $A -Dorg.gradle.native=false -cp $L org.gradle.launcher.GradleMain --console=plain --project-cache-dir $FORJA_BUILD/.cache "$@"
