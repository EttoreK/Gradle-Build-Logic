import java.security.MessageDigest

abstract class AuxiliarGeralHash {
    private static final int BUFFER = 8192

    static String calcularMd5(File arquivo) {
        MessageDigest md = MessageDigest.getInstance('MD5')
        arquivo.eachByte(BUFFER) { byte[] buf, int len -> md.update(buf, 0, len) }
        return md.digest().encodeHex().toString()
    }
}