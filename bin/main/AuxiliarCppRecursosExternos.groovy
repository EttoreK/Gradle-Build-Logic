import groovy.io.FileType
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.GradleException

abstract class AuxiliarCppRecursosExternos {
    static final String USO_CPP_BIB = 'cpp-bib-fontes'
    private static final char[] HEX = '0123456789abcdef'.toCharArray()
    static final List<String> SSH_OPCOES = [
        '-o', 'BatchMode=yes',
        '-o', 'ConnectTimeout=10',
        '-o', 'StrictHostKeyChecking=accept-new'
    ]
    // Extrai o nome da biblioteca a partir de <bib>/src/main
    static String nomeBib(File bibMainDir) {
        return bibMainDir.parentFile?.parentFile?.name ?: bibMainDir.name
    }

    static void executar(List<String> cmd, File dirTrabalho = null, String msgErro = null) {
        List<String> cmdStr = cmd.collect { it.toString() }
        ProcessBuilder pb = new ProcessBuilder(cmdStr)
        if (dirTrabalho != null) { pb.directory(dirTrabalho) }
        Process proc = pb.start()
        proc.outputStream.close() // fecha stdin para impedir travamento no Gradle Daemon
        proc.waitForProcessOutput(System.out, System.err)
        if (proc.exitValue() != 0) {
            throw new GradleException(
                msgErro ?: "Comando falhou (exit ${proc.exitValue()}): ${cmdStr.join(' ')}"
            )
        }
    }

    static String caminhoScp(File baseDir, File alvo) {
        try {
            return baseDir.toPath().toAbsolutePath().normalize().relativize(
                alvo.toPath().toAbsolutePath().normalize()
            ).toString().replace(File.separator, '/')
        } catch (IllegalArgumentException ignored) {
            return alvo.absolutePath.replace(File.separator, '/')
        }
    }
    // Encapsula comandos locais (Windows/Linux) ou remotos via SSH para a VM
    static List<String> comandoRemoto(boolean eWindows, boolean eLinux, String osAlvo,
        List<String> entradaCmds, File projDir, String dono, String sede, String dirRemoto,
        String extDir = null
    ) {
        if (eWindows && osAlvo == 'linux') {
            if (!dono || !sede || !dirRemoto) {
                throw new GradleException('Credenciais não configuradas pra Linux')
            }
            return [
                'ssh', "${dono}@${sede}",
                "mkdir -p '${dirRemoto}' && cd '${dirRemoto}' && ${entradaCmds.join(' ')}"
            ]
        } else if (eLinux && osAlvo == 'windows') {
            if (!dono || !sede || !dirRemoto) {
                throw new GradleException('Credenciais não configuradas pra Windows')
            }
            println ([
                'ssh', "${dono}@${sede}",
                "if not exist \"${dirRemoto}\" mkdir \"${dirRemoto}\" & " +
                "cd /d \"${dirRemoto}\" && ${entradaCmds.join(' ')}"
            ].join(' '))
            return [
                'ssh', "${dono}@${sede}",
                "if not exist \"${dirRemoto}\" mkdir \"${dirRemoto}\" & " +
                "cd /d \"${dirRemoto}\" && ${entradaCmds.join(' ')}"
            ]
        } else {
            String dirLocal = projDir.absolutePath
            if (eWindows) {
                if (extDir != null) {
                    return [
                        'cmd', '/c',
                        "set \"PATH=${extDir.replace('/', '\\')};%PATH%\" && " +
                        "cd /d \"${dirLocal}\" && ${entradaCmds.join(' ')}"
                    ]
                }
                return ['cmd', '/c', "cd /d \"${dirLocal}\" && ${entradaCmds.join(' ')}"]
            }
            return ['bash', '-c', "cd '${dirLocal}' && ${entradaCmds.join(' ')}"]
        }
    }
    // Copia recursivamente os recursos de asseios para a pasta de destino
    static void copiaRes(File asseiosDir, File destinoDir, String asseiosNome) {
        if (!asseiosDir.exists()) {
            println ">> AVISO: Pasta ${asseiosNome} não encontrada em: ${asseiosDir}"
            return
        }

        File recursDir = new File(destinoDir, 'recursos')
        if (!recursDir.exists()) { recursDir.mkdirs() }

        println ">> INFO: Copiando recursos de '${asseiosDir.name}' para '${recursDir.name}'..."
        asseiosDir.eachFileRecurse { File arq ->
            File destArq = new File(
                recursDir, asseiosDir.toPath().relativize(arq.toPath()).toString()
            )
            if (arq.isDirectory()) {
                destArq.mkdirs()
            } else {
                destArq.parentFile.mkdirs()
                Files.copy(arq.toPath(), destArq.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
    // Gera ícone PNG 64x64 a partir dos SVGs de asseios (nome livre, fallback 'favicon')
    static void criaFavicon(File asseiosDir, File genDir, boolean eWindows, String winDisc,
        String nomeIcone = 'favicon'
    ) {
        File fundoSVG = new File(asseiosDir, 'icones/appBackground.svg')
        File frenteSVG = new File(asseiosDir, 'icones/appForeground.svg')
        if (!fundoSVG.exists() || !frenteSVG.exists() || !nomeIcone) { return }

        String arqIcone = nomeIcone.endsWith('.png') ? nomeIcone : "${nomeIcone}.png"
        AuxiliarGeralIcones.mesclarIcone(
            fundoSVG, frenteSVG, new File(genDir, arqIcone),
            ['-resize', '64x64'], eWindows, winDisc
        )
    }
    // Converte arquivos de asseios (+ ícone gerado opcional) em um header C++
    static void embuteRes(File asseiosDir, File genDir, String asseiosNome,
        String nomeIcone = 'favicon', List<String> extensoesIgnoradas = []
    ) {
        File saidaHPP = new File(genDir, "${asseiosNome}.hpp")
        if (!asseiosDir.exists()) { return }
        saidaHPP.parentFile.mkdirs()

        Set<String> ignorar = extensoesIgnoradas.collect {
            it.toLowerCase().replaceFirst(/^\./, '')
        } as Set
        List<String> arqvs = []
        StringBuilder hpp = new StringBuilder()
        int idx = 0

        hpp.append('#pragma once\n')
        hpp.append('#include <cstdint>\n')
        hpp.append('#include <string>\n')
        hpp.append('#include <vector>\n')
        hpp.append('#include <map>\n\n')
        hpp.append("namespace ${asseiosNome} {\n")

        Closure<Void> adicionaBytes = { String chaveMapa, byte[] bytes ->
            String nomeVar = "res_${idx++}_${chaveMapa.replaceAll('[^a-zA-Z0-9]', '_')}"
            if (bytes.length == 0) {
                arqvs.add("\t\t{\"${chaveMapa}\", std::vector<uint8_t>{}}")
            } else {
                hpp.append("    const unsigned char ${nomeVar}[] = {")
                for (int i = 0; i < bytes.length; i++) {
                    if (i > 0) { hpp.append(', ') }
                    int b = bytes[i] & 0xFF
                    hpp.append('0x').append(HEX[b >>> 4]).append(HEX[b & 0x0F])
                }
                hpp.append('};\n')
                arqvs.add(
                    "\t\t{\"${chaveMapa}\", " +
                    "std::vector<uint8_t>(${nomeVar}, " + 
                    "${nomeVar} + sizeof(${nomeVar}))}"
                )
            }
        }

        asseiosDir.eachFileRecurse(FileType.FILES) { File arq ->
            String ext = arq.name.contains('.')
                ? arq.name.substring(arq.name.lastIndexOf('.') + 1).toLowerCase()
                : ''
            if (ext in ignorar) { return }

            String dir = asseiosDir.toPath().relativize(
                arq.toPath()
            ).toString().replace(File.separator, '/')
            adicionaBytes(dir, arq.readBytes())
        }

        if (nomeIcone) {
            String arqIcone = nomeIcone.endsWith('.png') ? nomeIcone : "${nomeIcone}.png"
            File pngInjetavel = new File(genDir, arqIcone)
            if (pngInjetavel.exists()) {
                adicionaBytes(arqIcone, pngInjetavel.readBytes())
            }
        }

        hpp.append('\n\tinline std::vector<uint8_t> Obter(const std::string& caminho) {\n')
        hpp.append('\t\tstatic std::map<std::string, std::vector<uint8_t>> arquivos = {\n')
        hpp.append(arqvs.join(',\n'))
        hpp.append('\n\t\t};\n')
        hpp.append('\t\tif (arquivos.count(caminho)) return arquivos[caminho];\n')
        hpp.append('\t\treturn {};\n')
        hpp.append('\t}\n')
        hpp.append('}\n')

        String conteudo = hpp.toString()
        if (!saidaHPP.exists() || saidaHPP.text != conteudo) {
            saidaHPP.text = conteudo
        }
    }
    // Gera header com macros #define a partir de um mapa flexível [CHAVE: valor]
    static void geraPropriedadesHpp(File genDir, Map<String, Object> propriedades,
        String nomeArquivo = 'propriedades.hpp'
    ) {
        File propHpp = new File(genDir, nomeArquivo)
        propHpp.parentFile.mkdirs()

        StringBuilder sb = new StringBuilder('#pragma once\n')
        propriedades.each { String chave, Object valor ->
            if (valor instanceof Number || valor instanceof Boolean) {
                sb.append("#define ${chave} ${valor}\n")
            } else {
                String escapado = String.valueOf(valor).replace('\\', '\\\\').replace('"', '\\"')
                sb.append("#define ${chave} \"${escapado}\"\n")
            }
        }

        String conteudo = sb.toString()
        if (!propHpp.exists() || propHpp.text != conteudo) {
            propHpp.text = conteudo
        }
    }
    // Coleta flamas -I de src/main/bib e das bibliotecas declaradas em cppBib
    static List<String> coletaIncludesBib(
        File projDir, boolean eRemoto, List<File> bibsDirs = []
    ) {
        List<String> flamas = []
        File bibDir = new File(projDir, 'src/main/bib')
        if (bibDir.exists()) {
            flamas << (
                eRemoto ? '-Isrc/main/bib'
                : "-I${bibDir.absolutePath.replace(File.separator, '/')}"
            )
            bibDir.eachDirRecurse { File dir ->
                if (eRemoto) {
                    String relativo = projDir.toPath().relativize(dir.toPath()).toString()
                    flamas << "-I${relativo.replace(File.separator, '/')}"
                } else {
                    flamas << "-I${dir.absolutePath.replace(File.separator, '/')}"
                }
            }
        }

        bibsDirs.each { File bibMainDir ->
            if (!bibMainDir.exists()) { return }
            String nome = nomeBib(bibMainDir)

            File hdrDir = new File(bibMainDir, 'headers')
            if (hdrDir.exists()) {
                flamas << (
                    eRemoto ? "-Ibibs/${nome}/src/main/headers"
                    : "-I${hdrDir.absolutePath.replace(File.separator, '/')}"
                )
            }

            File subBibDir = new File(bibMainDir, 'bib')
            if (subBibDir.exists()) {
                flamas << (
                    eRemoto ? "-Ibibs/${nome}/src/main/bib"
                    : "-I${subBibDir.absolutePath.replace(File.separator, '/')}"
                )
                subBibDir.eachDirRecurse { File dir ->
                    if (eRemoto) {
                        String rel = bibMainDir.toPath().relativize(dir.toPath()).toString()
                        flamas << "-Ibibs/${nome}/src/main/${rel.replace(File.separator, '/')}"
                    } else {
                        flamas << "-I${dir.absolutePath.replace(File.separator, '/')}"
                    }
                }
            }
        }
        return flamas
    }
    // Coleta arquivos .cpp locais e das bibliotecas declaradas em cppBib
    static List<String> coletaFontesCpp(
        File projDir,
        boolean eRemoto = false,
        List<File> bibsDirs = [],
        boolean ignorarEntryPoint = false
    ) {
        List<String> fontes = []
        ['src/main/cpp', 'src/main/bib/cpp'].each { String subDir ->
            File pasta = new File(projDir, subDir)
            if (pasta.exists()) {
                pasta.eachFileRecurse(FileType.FILES) { File arq ->
                    if (!arq.name.endsWith('.cpp')) { return }
                    if (ignorarEntryPoint && arq.name in ['main.cpp', 'app.cpp']) { return }
                    fontes << projDir.toPath().relativize(arq.toPath()).toString().replace(
                        File.separator, '/'
                    )
                }
            }
        }

        bibsDirs.each { File bibMainDir ->
            if (!bibMainDir.exists()) { return }
            String nome = nomeBib(bibMainDir)
            ['cpp', 'bib/cpp'].each { String subDir ->
                File pasta = new File(bibMainDir, subDir)
                if (pasta.exists()) {
                    pasta.eachFileRecurse(FileType.FILES) { File arq ->
                        if (!arq.name.endsWith('.cpp')) { return }
                        if (eRemoto) {
                            String rel = bibMainDir.toPath().relativize(arq.toPath()).toString()
                            fontes << "bibs/${nome}/src/main/${rel.replace(File.separator, '/')}"
                        } else {
                            fontes << arq.absolutePath.replace(File.separator, '/')
                        }
                    }
                }
            }
        }
        return fontes
    }
    // Envia cada biblioteca C++ para <baseRemota>/bibs/<nome>/src/main via SCP
    static void sincronizaBibs(Closure<List<String>> executaRemoto, String osAlvo, String sshAcesso,
        String baseRemota, File projDir, List<File> bibsDirs
    ) {
        if (!bibsDirs) { return }

        bibsDirs.each { File bibMainDir ->
            if (!bibMainDir.exists()) { return }
            String nome = nomeBib(bibMainDir)
            String destinoDir = "${baseRemota}/bibs/${nome}/src"
            String cmdDir = (osAlvo == 'windows')
                ? "if not exist \"${destinoDir.replace('/', '\\')}\" mkdir \"${destinoDir.replace('/', '\\')}\""
                : "mkdir -p '${destinoDir}'"
            executar(executaRemoto(osAlvo, [cmdDir]), null,
                "Falha ao preparar pasta remota da biblioteca '${nome}'!"
            )

            println ">> INFO: [${osAlvo.capitalize()}] Enviando biblioteca '${nome}'..."
            executar(['scp', '-r', '-p'] + SSH_OPCOES + [
                caminhoScp(projDir, bibMainDir),
                "${sshAcesso}:${destinoDir}/"
            ], projDir, "Falha no upload da biblioteca '${nome}'!"
            )
        }
    }
    // Flamas mínimas de compilação (aceita genDir nulo para bibliotecas sem asseios)
    static List<String> pegaFlamasComp(
        File projDir, File genDir, String alvo, String arqtt,
        String config, boolean eRemoto, boolean eWindowsHost, String stdCpp = 'c++26',
        String otimizacao = null, List<String> flamasExtras = [], List<File> bibsDirs = []
    ) {
        String osAlvo = alvo.toLowerCase()
        String opt = otimizacao ?: (config == 'Release' ? '-Os' : '-O0')
        List<String> flamas = ["-std=${stdCpp}", opt, '-Wdeprecated']

        if (config == 'Debug') {
            flamas << '-g1'
            if (osAlvo == 'windows' && stdCpp == 'c++26') {
                flamas << '-D__cpp_lib_constexpr_exceptions=0'
            }
        } else if (config == 'Release' && osAlvo in ['windows', 'linux']) {
            flamas.addAll(['-ffunction-sections', '-fdata-sections'])
            if (osAlvo == 'linux') flamas << '-flto=auto'
        }

        if (osAlvo in ['windows', 'linux'] && arqtt in ['X86', 'X86-64']) {
            flamas << (arqtt == 'X86' ? '-m32' : '-m64')
        }

        if (eRemoto) {
            flamas << '-Isrc/main/headers'
            if (genDir != null) {
                if (eWindowsHost && osAlvo == 'windows') {
                    flamas << "-I${genDir.absolutePath.replace(File.separator, '/')}"
                } else {
                    flamas.addAll(['-Ibuild/tmp/generated', '-Ibuild/tmp'])
                }
            }
        } else {
            flamas << "-I${projDir.absolutePath.replace(File.separator, '/')}/src/main/headers"
            if (genDir != null) {
                flamas << "-I${genDir.absolutePath.replace(File.separator, '/')}"
            }
        }

        flamas.addAll(coletaIncludesBib(projDir, eRemoto, bibsDirs))
        if (flamasExtras) { flamas.addAll(flamasExtras) }
        return flamas
    }
    // Flamas mínimas de linkagem com separação explícita entre bibliotecas estáticas e dinâmicas
    static List<String> pegaFlamasLink(String alvo, String arqtt, String config, 
        List<String> flamasEstaticas = [], List<String> flamasDinamicas = [],
        List<String> flamasExtras = []
    ) {
        String osAlvo = alvo.toLowerCase()
        List<String> flamas = []

        if (config == 'Release' && osAlvo in ['windows', 'linux']) { 
            flamas << '-Wl,--gc-sections'
            if (osAlvo == 'linux') {
                flamas.addAll(['-flto=auto', '-flto-partition=one'])
            }
            flamas << '-s'
        }

        if (osAlvo == 'windows') {
            if (flamasEstaticas) {
                flamas.addAll(['-Wl,-Bstatic', '-Wl,--start-group'])
                flamas.addAll(flamasEstaticas)
                flamas << '-Wl,--end-group'
            }
            if (flamasDinamicas) {
                flamas.addAll(['-Wl,-Bdynamic', '-Wl,--start-group'])
                flamas.addAll(flamasDinamicas)
                flamas << '-Wl,--end-group'
            }
            // Runtime mínimo C++ estático no MinGW para não depender de libstdc++-6.dll
            flamas.addAll([
                '-Wl,-Bstatic', '-lstdc++', '-lwinpthread',
                '-Wl,-Bdynamic', '-static-libgcc', '-static-libstdc++'
            ])
        } else if (osAlvo == 'linux') {
            if (arqtt == 'X86') {
                flamas.addAll(['-m32', '-Wl,-m,elf_i386', '-L/usr/lib/i386-linux-gnu'])
            } else {
                flamas.addAll([
                    '-m64', '-Wl,-m,elf_x86_64', '-L/usr/local/lib', '-L/usr/lib/x86_64-linux-gnu'
                ])
            }
            if (flamasEstaticas) {
                flamas.addAll(['-Wl,-Bstatic', '-Wl,--start-group'])
                flamas.addAll(flamasEstaticas)
                flamas << '-Wl,--end-group'
            }
            flamas << '-Wl,-Bdynamic'
            if (flamasDinamicas) { flamas.addAll(flamasDinamicas) }
            flamas.addAll(['-pthread', '-static-libgcc', '-static-libstdc++'])
        } else {
            // Clang/Apple ld64 e NDK não usam -Wl,-Bstatic / --start-group
            if (flamasEstaticas) { flamas.addAll(flamasEstaticas) }
            if (flamasDinamicas) { flamas.addAll(flamasDinamicas) }
        }

        if (flamasExtras) { flamas.addAll(flamasExtras) }
        return flamas
    }
    // Motor genérico de instalação de pacotes (MSYS2 no Windows, apt no Linux)
    static void instalaDeps(Closure<List<String>> executaRemoto, String winDisc,
        List<String> winDeps = [], List<String> linDeps = [], boolean habilitarI386 = false
    ) {
        if (winDeps) {
            println '>> INFO: Instalando dependências do Windows...'
            try {
                Process procWin = executaRemoto('windows', [
                    "${winDisc}:/msys64/usr/bin/bash.exe -l -c",
                    "\"pacman -Syu --needed --noconfirm ${winDeps.join(' ')}\""
                ]).execute()
                procWin.waitForProcessOutput(System.out, System.err)
                if (procWin.exitValue() != 0) {
                    println ">> ERRO: Falha ao instalar no Windows (Código: ${procWin.exitValue()})"
                }
            } catch (Exception e) {
                println ">> AVISO: VM Windows indisponível. ${e.message}"
            }
        }

        if (linDeps) {
            println '>> INFO: Instalando dependências do Linux...'
            List<String> cmdsLin = []
            if (habilitarI386) { cmdsLin.addAll(['sudo dpkg --add-architecture i386', '&&']) }
            cmdsLin.addAll(['sudo apt update', '&&', 'sudo apt install', '-y', linDeps.join(' ')])
            try {
                Process procLin = executaRemoto('linux', cmdsLin).execute()
                procLin.waitForProcessOutput(System.out, System.err)
                if (procLin.exitValue() != 0) {
                    println ">> ERRO: Falha ao instalar no Linux (Código: ${procLin.exitValue()})"
                }
            } catch (Exception e) {
                println ">> AVISO: VM Linux indisponível. ${e.message}"
            }
        }
    }

    static List pegaDefinicoes(String taskName) {
        return [
            taskName.contains('Release') ? 'Release' : 'Debug',
            (taskName.contains('Windows') || taskName.contains('windows')) ? 'Windows' : 'Linux',
            (
                taskName.contains('X86') && !taskName.contains('X86-64') && 
                !taskName.contains('x86_64')
            )
                ? 'X86' : 'X86-64',
            taskName.contains('Test') || taskName.contains('test')
        ]
    }

    static List<File> coletaFontesBibs(Set<FileSystemLocation> locs) {
        return locs.collectMany { FileSystemLocation loc ->
            List<File> arqs = []
            ['cpp', 'bib/cpp'].each { String sub ->
                File pasta = new File(loc.asFile, sub)
                if (pasta.exists()) {
                    pasta.eachFileRecurse(FileType.FILES) { File arq ->
                        if (arq.name.endsWith('.cpp')) { arqs << arq }
                    }
                }
            }
            return arqs
        }
    }

    static List<File> coletaHeadersBibs(Set<FileSystemLocation> locs) {
        return locs.collectMany { FileSystemLocation loc ->
            List<File> dirs = []
            File hdr = new File(loc.asFile, 'headers')
            if (hdr.exists()) { dirs << hdr }
            File bib = new File(loc.asFile, 'bib')
            if (bib.exists()) {
                dirs << bib
                bib.eachDirRecurse { File sub -> dirs << sub }
            }
            return dirs
        }
    }
}