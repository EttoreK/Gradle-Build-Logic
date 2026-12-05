import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Objects
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.provider.ValueSourceSpec

abstract class AuxiliarGeralLeitorDePropriedades implements ValueSource<Map<String, String>, Params> {
    private static final String CHAVE_NOME = 'nome.exposto'
    private static final String CHAVE_CACHE = 'manter.cache'
    enum Escopo {LOCAL, PROGRAMA, SECRETO}
    static final Escopo LOCAL = Escopo.LOCAL
    static final Escopo PROGRAMA = Escopo.PROGRAMA
    static final Escopo SECRETO = Escopo.SECRETO

    static final class InfoEscopo implements Serializable {
        private static final long serialVersionUID = 1L

        final String nomeArquivo
        final boolean manterCache

        InfoEscopo(String nomeArquivo, boolean manterCache) {
            this.nomeArquivo = nomeArquivo
            this.manterCache = manterCache
        }

        @Override
        boolean equals(Object outro) {
            if (this.is(outro)) { return true }
            if (!(outro instanceof InfoEscopo)) { return false }
            InfoEscopo info = (InfoEscopo) outro
            return manterCache == info.manterCache && Objects.equals(nomeArquivo, info.nomeArquivo)
        }

        @Override
        int hashCode() {
            return Objects.hash(nomeArquivo, manterCache)
        }
    }
    // Lê apenas os metadados de indice sem expor credenciais ao Configuration Cache
    abstract static class IndiceEscopos implements ValueSource<Map<Escopo, InfoEscopo>, IndiceEscopos.Params> {
        interface Params extends ValueSourceParameters { DirectoryProperty getDiretorioRaiz() }

        @Override
        Map<Escopo, InfoEscopo> obtain() {
            File raiz = parameters.diretorioRaiz.get().asFile
            String extensao = Project.GRADLE_PROPERTIES.dropWhile { (it as char).isLetter() }
            Map<Escopo, InfoEscopo> indice = new EnumMap<>(Escopo)

            (raiz.listFiles() ?: [] as File[]).findAll { File arq ->
                arq.isFile() && arq.name != Project.GRADLE_PROPERTIES && arq.name.endsWith(extensao)
            }.sort { it.name }.each { File arq ->
                Properties props = carregarProperties(arq)
                String nomeExposto = props.getProperty(CHAVE_NOME)?.trim()
                if (!nomeExposto) { return }
                Escopo escopo = Escopo.values().find { it.name().equalsIgnoreCase(nomeExposto) }
                if (escopo != null) {
                    boolean manterCache = Boolean.parseBoolean(
                        props.getProperty(CHAVE_CACHE, Boolean.TRUE.toString())
                    )
                    indice.put(escopo, new InfoEscopo(arq.name, manterCache))
                }
            }

            return Collections.unmodifiableMap(indice)
        }
    }

    interface Params extends ValueSourceParameters {
        RegularFileProperty getPropertiesFile()
        Property<Boolean> getManterCache()
    }

    @Override
    Map<String, String> obtain() {
        if (!parameters.manterCache.getOrElse(true)) { throw new IllegalStateException(
            'Escopo marcado com manter.cache=false. Use localizarArquivo() + lerEmExecucao().'
        )}
        return lerEmExecucao(parameters.propertiesFile.getOrNull()?.asFile)
    }
    // Para escopos com manter.cache=true, retorna mapa vazio se ausente
    static Provider<Map<String, String>> obter(
        ProviderFactory providers, Directory diretorioRaiz, Escopo escopo
    ) {
        Provider<InfoEscopo> infoProv = obterInfo(providers, diretorioRaiz, escopo)
        return providers.of(AuxiliarGeralLeitorDePropriedades) { ValueSourceSpec<Params> spec ->
            spec.parameters.manterCache.set(infoProv.map { it.manterCache })
            spec.parameters.propertiesFile.set(diretorioRaiz.file(infoProv.map { it.nomeArquivo }))
        }
    }
    // Resolve apenas o caminho do arquivo
    static Provider<RegularFile> localizarArquivo(
        ProviderFactory providers, Directory diretorioRaiz, Escopo escopo
    ) {
        return diretorioRaiz.file(
            obterInfo(providers, diretorioRaiz, escopo).map { it.nomeArquivo }
        )
    }
    // Leitura direta fora do cache
    static Map<String, String> lerEmExecucao(File arquivo) {
        if (arquivo == null || !arquivo.isFile()) { return Collections.emptyMap() }
        Properties props = carregarProperties(arquivo)
        Map<String, String> mapa = new LinkedHashMap<>()
        props.stringPropertyNames().each { String chave ->
            if (chave != CHAVE_NOME && chave != CHAVE_CACHE) {
                mapa.put(chave, props.getProperty(chave))
            }
        }

        return Collections.unmodifiableMap(mapa)
    }

    private static Provider<InfoEscopo> obterInfo(
        ProviderFactory providers, Directory diretorioRaiz, Escopo escopo
    ) {
        return providers.of(IndiceEscopos) { ValueSourceSpec<IndiceEscopos.Params> spec ->
            spec.parameters.diretorioRaiz.set(diretorioRaiz)
        }.map { Map<Escopo, InfoEscopo> indice -> indice.get(escopo) }
    }

    private static Properties carregarProperties(File arquivo) {
        Properties props = new Properties()
        Files.newBufferedReader(arquivo.toPath(), StandardCharsets.UTF_8).withCloseable {
            props.load(it)
        }
        
        return props
    }
}