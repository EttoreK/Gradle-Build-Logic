import org.gradle.api.GradleException

abstract class AuxiliarGeralIcones {
    static void mesclarIcone(File fundoSvg, File frenteSvg, File destino, List<String> opcoesMagick, 
        boolean eWindows, String winDisc = 'C'
    ) {
        if (!fundoSvg.exists()) { throw new GradleException('Faltou o SVG de Fundo!') }
        if (!frenteSvg.exists()) { throw new GradleException('Faltou o SVG de Frente!') }

        destino.parentFile?.mkdirs()

        String msysBin = "${winDisc}:/msys64/ucrt64/bin"
        String magickCmd = eWindows ? "${msysBin}/magick.exe" : 'magick'

        List<String> cmd = [
            magickCmd,
            '-background', 'none',
            fundoSvg.absolutePath.replace('\\', '/'),
            frenteSvg.absolutePath.replace('\\', '/'),
            '-gravity', 'center', '-composite'
        ]
        cmd.addAll(opcoesMagick)
        cmd << destino.absolutePath.replace('\\', '/')

        ProcessBuilder pb = new ProcessBuilder(cmd)
        if (eWindows) {
            pb.environment().put(
                'PATH', msysBin + File.pathSeparator + pb.environment().get('PATH')
            )
        }

        StringBuilder erro = new StringBuilder()
        Process processo = pb.start()
        processo.waitForProcessOutput(System.out, erro)
        if (processo.exitValue() != 0) {
            throw new GradleException(
                "Falha no ImageMagick ao gerar '${destino.name}': ${erro.toString().trim()}"
            )
        }
    }
}