import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult

abstract class AuxiliarJavaPercepcao {
    static boolean atualizarClasspath(File classpathArq, Collection<File> jars,
        Map<String, String> blocosSrc = [:], boolean limparInexistentes = true
    ) {
        if (!classpathArq.exists() || !classpathArq.canWrite()) { return false }

        String xmlOriginal = classpathArq.text
        String xmlArq = xmlOriginal

        if (limparInexistentes) {
            List<String> linhasLimpas = []
            xmlOriginal.eachLine { String linha ->
                String caminho = linha.contains('kind="lib"')
                    ? linha.find(~/path="([^"]+)"/) { _, valor -> valor }
                    : null
                if (!caminho || new File(caminho).exists()) { linhasLimpas << linha }
            }
            xmlArq = linhasLimpas.join('\n')
        }

        StringBuilder novasEntradas = new StringBuilder()
        blocosSrc.each { String marcador, String blocoXml ->
            if (!xmlArq.contains(marcador)) { novasEntradas.append(blocoXml) }
        }

        jars.each { File arq ->
            String caminho = arq.absolutePath.replace(File.separator, '/')
            if (caminho.endsWith('.jar') && !xmlArq.contains("path=\"${caminho}\"")) {
                novasEntradas.append("    <classpathentry kind=\"lib\" path=\"${caminho}\"/>\n")
            }
        }

        if (novasEntradas.length() > 0 || xmlArq != xmlOriginal) {
            if (novasEntradas.length() > 0) {
                xmlArq = xmlArq.replace('</classpath>', "${novasEntradas.toString()}</classpath>")
            }
            classpathArq.text = xmlArq
            return true
        }
        return false
    }

    static TestListener criarResumoTestesListener() {
        return new ResumoTestesListener()
    }

    private static class ResumoTestesListener implements TestListener {
        @Override void beforeSuite(TestDescriptor suite) {}
        @Override void beforeTest(TestDescriptor test) {}
        @Override void afterTest(TestDescriptor test, TestResult result) {}

        @Override
        void afterSuite(TestDescriptor desc, TestResult result) {
            if (!desc.parent) {
                println '\n======================================================='
                println "\tRESULTADO DOS TESTES: ${result.resultType}\n"
                println "\tTotal de testes: ${result.testCount}\n" +
                    "\tsucessos: ${result.successfulTestCount} " +
                    "| falhas: ${result.failedTestCount} " +
                    "| pulados: ${result.skippedTestCount}"
                println '======================================================='
            }
        }
    }
}