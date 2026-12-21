import groovy.io.FileType
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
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

    static List<File> coletaDirsBib(File bibDir) {
        List<File> dirs = []
        if (!bibDir.exists()) { return dirs }
        dirs << bibDir
        (bibDir.listFiles()?.findAll { it.isDirectory() }?.sort { it.name } ?: []).each { 
            File sub -> if (sub.name.startsWith('.') || sub.name == 'cpp') { return }
            File incDir = new File(sub, 'include')
            File srcDir = new File(sub, 'src')
            if (incDir.isDirectory()) {
                dirs << incDir
            } else if (srcDir.isDirectory()) {
                dirs << srcDir
            } else {
                dirs << sub
            }
        }

        return dirs
    }

    static String executar(List<String> cmd, File dirTrabalho = null, String msgErro = null,
        String dirBinWin = null, boolean capturar = false
    ) {
        List<String> cmdStr = cmd.collect { it.toString() }
        ProcessBuilder pb = new ProcessBuilder(cmdStr)
        if (dirTrabalho != null) { pb.directory(dirTrabalho) }
        if (capturar) { pb.redirectErrorStream(true) }
        if (dirBinWin) {
            Map<String, String> amb = pb.environment()
            String chavePath = amb.keySet().find { it.equalsIgnoreCase('PATH') } ?: 'PATH'
            amb.put(
                chavePath,
                dirBinWin.replace('/', '\\') + File.pathSeparator + (amb.get(chavePath) ?: '')
            )
        }

        Process proc = pb.start()
        proc.outputStream.close()

        if (capturar) {
            String saida = proc.inputStream.getText('UTF-8')
            int codigo = proc.waitFor()
            if (codigo != 0) {
                throw new GradleException(
                    (msgErro ?: "Erro ao executar:\n${cmdStr.join(' ')}") + "\n\n${saida}"
                )
            }
            return saida
        }

        proc.waitForProcessOutput(System.out, System.err)
        if (proc.exitValue() != 0) {
            throw new GradleException(
                msgErro ?: "Comando falhou (exit ${proc.exitValue()}): ${cmdStr.join(' ')}"
            )
        }
        return ''
    }

    static String hashCurto(String texto) {
        MessageDigest md = MessageDigest.getInstance('SHA-256')
        return md.digest(texto.getBytes('UTF-8')).encodeHex().toString().take(12)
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
            return ['ssh', '-n'] + SSH_OPCOES + ["${dono}@${sede}",
                "mkdir -p '${dirRemoto}' && cd '${dirRemoto}' && ${entradaCmds.join(' ')}"
            ]
        } else if (eLinux && osAlvo == 'windows') {
            if (!dono || !sede || !dirRemoto) {
                throw new GradleException('Credenciais não configuradas pra Windows')
            }
            return ['ssh', '-n'] + SSH_OPCOES + ["${dono}@${sede}",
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

        println ">> INFO: Copiando recursos de '${asseiosDir.name}' para '${recursDir.name}'"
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
        genDir.mkdirs()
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
                pngInjetavel.delete()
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
    static List<String> coletaIncludesBib(File projDir, boolean eRemoto, List<File> bibsDirs = []) {
        List<String> flamas = []
        coletaDirsBib(new File(projDir, 'src/main/bib')).each { File dir ->
            String caminho = eRemoto
                ? projDir.toPath().relativize(dir.toPath()).toString().replace(File.separator, '/')
                : dir.absolutePath.replace(File.separator, '/')
            flamas.addAll(['-isystem', caminho])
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

            coletaDirsBib(new File(bibMainDir, 'bib')).each { File dir ->
                String caminho = eRemoto ? "bibs/${nome}/src/main/" +
                    bibMainDir.toPath().relativize(dir.toPath()).toString().replace(
                        File.separator, '/'
                    ) : dir.absolutePath.replace(File.separator, '/')
                flamas.addAll(['-isystem', caminho])
            }
        }

        return flamas
    }
    // Coleta arquivos .cpp locais e das bibliotecas declaradas em cppBib
    static List<String> coletaFontesCpp(File projDir, boolean eRemoto = false,
        List<File> bibsDirs = [], boolean ignorarEntryPoint = false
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

            println ">> INFO: [${osAlvo.capitalize()}] Enviando biblioteca '${nome}'"
            executar(['scp', '-r', '-p'] + SSH_OPCOES + [
                caminhoScp(projDir, bibMainDir),
                "${sshAcesso}:${destinoDir}/"
            ], projDir, "Falha no upload da biblioteca '${nome}'!"
            )
        }
    }
    // Flamas mínimas de compilação (aceita genDir nulo para bibliotecas sem asseios)
    static List<String> pegaFlamasComp(File projDir, File genDir, String alvo, String arqtt,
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
                    flamas << '-Ibuild/generated'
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
            if (osAlvo == 'linux') flamas << '-flto=auto'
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
            println '>> INFO: Instalando dependências do Windows'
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
            println '>> INFO: Instalando dependências do Linux'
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
            dirs.addAll(coletaDirsBib(new File(loc.asFile, 'bib')))
            return dirs
        }
    }
    // Lê apenas a 1ª regra do arquivo .d (ignora alvos phony do -MP)
    static boolean precisaRecompilarObj(
        File projDir, File srcArq, File objArq, File depArq, File pchGch = null
    ) {
        if (!objArq.exists() || !depArq.exists()) { return true }
        long objTempo = objArq.lastModified()
        if (srcArq.lastModified() > objTempo) { return true }
        if (pchGch != null && pchGch.exists() && pchGch.lastModified() > objTempo) { return true }

        String semQuebras = depArq.getText('UTF-8').replaceAll(/\\\r?\n/, ' ')
        String primeiraRegra = semQuebras.readLines().find { it.contains(': ') }
        if (!primeiraRegra) { return true }

        String listaDeps = primeiraRegra.replaceFirst(/^.*?:\s+/, '').trim()
        if (listaDeps.isEmpty()) { return true }

        for (String depBruto : listaDeps.split(/(?<!\\)\s+/)) {
            String dep = depBruto.replace('\\ ', ' ').trim()
            if (dep.isEmpty()) { continue }
            File depArqItem = new File(dep)
            if (!depArqItem.isAbsolute()) { depArqItem = new File(projDir, dep) }
            if (!depArqItem.exists() || depArqItem.lastModified() > objTempo) { return true }
        }
        return false
    }
    // Compila PCH opcional + objetos .o em paralelo com cache incremental e linka localmente
    static void compilarELinkarLocal(
        File projDir, File buildDir, String osAlvo, String arqtt, String config, String winDisc, 
        List<String> compFlags, List<String> fontes, List<String> linkFlags, File saidaLocal, 
        String pch = null, List<String> objsExtras = [], Closure<Boolean> filtroPch = null
    ) {
        boolean ehWin = (osAlvo == 'windows')
        String msysSub = (arqtt == 'X86') ? 'mingw32' : 'ucrt64'
        String gpp = ehWin ? "${winDisc}:/msys64/${msysSub}/bin/g++.exe" : 'g++'
        String dirBinWin = ehWin ? "${winDisc}:/msys64/${msysSub}/bin" : null
        String pchAtivo = (pch != null && !pch.trim().isEmpty()) ? pch : null

        File objsDir = new File(
            buildDir, "cache/objs/${osAlvo}/${arqtt.toLowerCase()}/${config.toLowerCase()}"
        )
        File pchDir = new File(objsDir, 'pch')
        objsDir.mkdirs()
        // Invalida .o e .gch somente se flags ou conteúdo do PCH mudarem
        File hashArq = new File(objsDir, 'flags.hash')
        String hashAtual = hashCurto(compFlags.join(' ') + '\n' + (pchAtivo ?: ''))
        if (!hashArq.exists() || hashArq.getText('UTF-8').trim() != hashAtual) {
            objsDir.deleteDir()
            objsDir.mkdirs()
            hashArq.setText(hashAtual, 'UTF-8')
        }

        File pchHdr = null
        File pchGch = null
        if (pchAtivo) {
            pchDir.mkdirs()
            pchHdr = new File(pchDir, 'pch.hpp')
            pchGch = new File(pchDir, 'pch.hpp.gch')
            File pchDep = new File(pchDir, 'pch.d')
            if (!pchHdr.exists() || pchHdr.getText('UTF-8') != pchAtivo) {
                pchHdr.setText(pchAtivo, 'UTF-8')
            }
            if (precisaRecompilarObj(projDir, pchHdr, pchGch, pchDep)) {
                println ">> INFO: Gerando PCH [${osAlvo}-${arqtt}-${config}]"
                List<String> cmdPch = [gpp] + compFlags + [
                    '-MD', '-MP', '-MF', pchDep.absolutePath.replace('\\', '/'),
                    '-x', 'c++-header',
                    pchHdr.absolutePath.replace('\\', '/'),
                    '-o', pchGch.absolutePath.replace('\\', '/')
                ]
                String outPch = executar(cmdPch, projDir, 'Falha ao gerar PCH!', dirBinWin, true)
                if (outPch.trim()) { print outPch }
            }
        }

        Closure<Boolean> usaPchFn = filtroPch ?: { String f ->
            f.startsWith('src/main/cpp/') || f.startsWith('src/test/cpp/')
        }

        List<File> todosObjs = []
        List<Map> tarefasComp = []
        fontes.each { String fonte ->
            String fonteNorm = fonte.replace('\\', '/')
            File srcArq = new File(fonteNorm)
            if (!srcArq.isAbsolute()) { srcArq = new File(projDir, fonteNorm) }

            String baseNome = srcArq.name.replaceAll(/\.cpp$/, '')
            String sufixo = hashCurto(srcArq.canonicalPath.replace('\\', '/'))
            File objArq = new File(objsDir, "${baseNome}_${sufixo}.o")
            File depArq = new File(objsDir, "${baseNome}_${sufixo}.d")
            boolean usaPch = (pchGch != null) && usaPchFn(fonteNorm)

            todosObjs << objArq
            if (precisaRecompilarObj(projDir, srcArq, objArq, depArq, usaPch ? pchGch : null)) {
                tarefasComp << [src: srcArq, obj: objArq, dep: depArq, usaPch: usaPch]
            }
        }

        if (!tarefasComp.isEmpty()) {
            int threads = Math.max(
                1, Math.min(tarefasComp.size(), Runtime.runtime.availableProcessors())
            )
            println ">> INFO: Compilando ${tarefasComp.size()}/${fontes.size()} arquivo(s) em ${threads} thread(s)"
            ExecutorService pool = Executors.newFixedThreadPool(threads)
            try {
                List<Future<String>> futuros = tarefasComp.collect { Map<String, Object> item ->
                    pool.submit({
                        File src = (File) item.src
                        File obj = (File) item.obj
                        File dep = (File) item.dep
                        List<String> cmd = [gpp] + compFlags
                        if (item.usaPch) {
                            cmd.addAll([
                                '-Winvalid-pch', '-include', pchHdr.absolutePath.replace('\\', '/')
                            ])
                        }
                        cmd.addAll([
                            '-MMD', '-MP', '-MF', dep.absolutePath.replace('\\', '/'),
                            '-c', src.absolutePath.replace('\\', '/'),
                            '-o', obj.absolutePath.replace('\\', '/')
                        ])
                        String saida = executar(
                            cmd, projDir, "Falha ao compilar ${src.name}!", dirBinWin, true
                        )
                        if (saida.trim()) {
                            synchronized (System.out) { print saida }
                        }
                        return src.name
                    } as Callable<String>)
                }
                for (Future<String> f : futuros) {
                    try {
                        f.get()
                    } catch (ExecutionException e) {
                        pool.shutdownNow()
                        Throwable causa = e.cause
                        throw (causa instanceof GradleException)
                            ? (GradleException) causa
                            : new GradleException(causa?.message ?: e.message, causa)
                    }
                }
            } finally {
                pool.shutdown()
            }
        } else {
            println '>> INFO: Todos os objetos .o estão atualizados.'
        }
        // Response file (@link.rsp) evita estouro do limite de linha de comando no Windows
        saidaLocal.parentFile.mkdirs()
        File rspArq = new File(objsDir, "link_${saidaLocal.name}.rsp")
        List<String> linhasRsp = todosObjs.collect { "\"${it.absolutePath.replace('\\', '/')}\"" }
        objsExtras.each { String extra -> linhasRsp << "\"${extra.replace('\\', '/')}\"" }
        linhasRsp.addAll(linkFlags.collect { String f ->
            f.startsWith('-') ? f : "\"${f.replace('\\', '/')}\""
        })
        rspArq.setText(linhasRsp.join('\n'), 'UTF-8')

        println ">> INFO: Linkando ${saidaLocal.name}"
        List<String> cmdLink = [
            gpp, '-o', saidaLocal.absolutePath.replace('\\', '/'),
            "@${rspArq.absolutePath.replace('\\', '/')}"
        ]

        try {
            String saidaLink = executar(
                cmdLink, projDir, "Falha na linkagem de ${saidaLocal.name}!", dirBinWin, true
            )
            if (saidaLink.trim()) { print saidaLink }
        } finally {
            rspArq.delete()
        }
    }
    // Compila na VM Linux via Makefile incremental + PCH opcional + make -j$(nproc)
    static void compilarELinkarRemotoLinux(Closure<List<String>> executaRemoto, String sshAcesso, 
        String baseRemota, File projDir, File buildDir, String arqtt, String config,
        List<String> compFlags, List<String> fontes, List<String> linkFlags, String saidaRemota, 
        String pch = null, List<String> objsExtras = [], Closure<Boolean> filtroPch = null
    ) {
        String chave = "${arqtt.toLowerCase()}/${config.toLowerCase()}"
        String objRel = "build/cache/objs/linux/${chave}"
        String pchAtivo = (pch != null && !pch.trim().isEmpty()) ? pch : null
        String hashAtual = hashCurto(compFlags.join(' ') + '\n' + (pchAtivo ?: ''))

        File dirMkLocal = new File(buildDir, "cache/remote_mk/${chave}")
        dirMkLocal.mkdirs()

        Closure<Boolean> usaPchFn = filtroPch ?: { String f ->
            f.startsWith('src/main/cpp/') || f.startsWith('src/test/cpp/')
        }

        StringBuilder mk = new StringBuilder()
        mk << "CXX := g++\n"
        mk << "CXXFLAGS := ${compFlags.join(' ')}\n"
        mk << "LDFLAGS := ${linkFlags.join(' ')}\n"
        if (pchAtivo) {
            mk << "PCH_HDR := ${objRel}/pch/pch.hpp\n"
            mk << "PCH_GCH := \$(PCH_HDR).gch\n"
            mk << "PCH_DEP := ${objRel}/pch/pch.d\n"
        }
        mk << "EXTRA_OBJS := ${objsExtras.join(' ')}\n"
        mk << "TARGET := ${saidaRemota}\n\n"

        List<String> objsRemotos = []
        StringBuilder regras = new StringBuilder()
        fontes.each { String fonte ->
            String fonteNorm = fonte.replace('\\', '/')
            String baseNome = new File(fonteNorm).name.replaceAll(/\.cpp$/, '')
            String obj = "${objRel}/${baseNome}_${hashCurto(fonteNorm)}.o"
            objsRemotos << obj
            boolean usaPch = (pchAtivo != null) && usaPchFn(fonteNorm)
            String depPch = usaPch ? ' $(PCH_GCH)' : ''
            String flagPch = usaPch ? ' -Winvalid-pch -include $(PCH_HDR)' : ''
            regras << "${obj}: ${fonteNorm}${depPch}\n"
            regras << "\t@mkdir -p ${objRel}\n"
            regras << "\t\$(CXX) \$(CXXFLAGS)${flagPch} -MMD -MP -c \$< -o \$@\n\n"
        }

        mk << "OBJS := ${objsRemotos.join(' ')}\n"
        mk << "DEPS := \$(OBJS:.o=.d)\n\n"
        mk << "all: \$(TARGET)\n\n"
        if (pchAtivo) {
            mk << "\$(PCH_GCH): \$(PCH_HDR)\n"
            mk << "\t\$(CXX) \$(CXXFLAGS) -MD -MP -MT \$(PCH_GCH) -MF \$(PCH_DEP) -x c++-header \$< -o \$@\n\n"
        }
        mk << "\$(TARGET): \$(OBJS) \$(EXTRA_OBJS)\n"
        mk << "\t@mkdir -p \$(dir \$@)\n"
        mk << "\t\$(CXX) \$(OBJS) \$(EXTRA_OBJS) \$(LDFLAGS) -o \$@\n\n"
        mk << regras
        mk << "-include \$(DEPS)\n"
        if (pchAtivo) {
            mk << "-include \$(PCH_DEP)\n"
        }

        File mkLocal = new File(dirMkLocal, 'Makefile')
        String mkTexto = mk.toString()
        if (!mkLocal.exists() || mkLocal.getText('UTF-8') != mkTexto) {
            mkLocal.setText(mkTexto, 'UTF-8')
        }

        String cmdPrep = "mkdir -p '${objRel}/pch' && " +
            "if [ \"\$(cat '${objRel}/flags.hash' 2>/dev/null)\" != '${hashAtual}' ]; then " +
            "rm -rf '${objRel}'/*.o '${objRel}'/*.d '${objRel}/pch'/*.gch '${objRel}/pch'/*.d && " +
            "printf '%s' '${hashAtual}' > '${objRel}/flags.hash'; fi"
        executar(
            executaRemoto('linux', [cmdPrep]), null,
            'Falha ao preparar cache incremental na VM Linux!'
        )

        executar(
            ['scp', '-p'] + SSH_OPCOES + [
                caminhoScp(projDir, mkLocal),
                "${sshAcesso}:${baseRemota}/${objRel}/Makefile"
            ],
            projDir, 'Falha ao enviar Makefile para a VM Linux!'
        )

        if (pchAtivo) {
            // Só reescreve se mudou, preservando no scp -p para não invalidar o .gch
            File pchLocal = new File(dirMkLocal, 'pch.hpp')
            if (!pchLocal.exists() || pchLocal.getText('UTF-8') != pchAtivo) {
                pchLocal.setText(pchAtivo, 'UTF-8')
            }
            executar(
                ['scp', '-p'] + SSH_OPCOES + [
                    caminhoScp(projDir, pchLocal),
                    "${sshAcesso}:${baseRemota}/${objRel}/pch/pch.hpp"
                ],
                projDir, 'Falha ao enviar PCH para a VM Linux!'
            )
        }

        executar(
            executaRemoto('linux', ["make -j\$(nproc) -f '${objRel}/Makefile'"]),
            null, "Falha na compilação incremental Linux [${arqtt}-${config}]!"
        )
    }
}