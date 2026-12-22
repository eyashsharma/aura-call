import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Packs the engine folder into an update file and signs it. build.sh runs it. */
public class SignUpdate {
    public static void main(String[] args) throws Exception {
        Path engine = Paths.get(args[0]);
        char[] password = Files.readString(Paths.get(args[2])).trim().toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(args[1])) {
            store.load(in, password);
        }
        PrivateKey key = (PrivateKey) store.getKey(store.aliases().nextElement(), password);

        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(packed); Stream<Path> walk = Files.walk(engine)) {
            List<Path> files = walk.filter(Files::isRegularFile).sorted().collect(Collectors.toList());
            for (Path file : files) {
                zip.putNextEntry(new ZipEntry(engine.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, zip);
            }
        }
        byte[] header = "AURA-CALL-UPDATE".getBytes(StandardCharsets.US_ASCII);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(header);
        signer.update(packed.toByteArray());
        try (OutputStream out = Files.newOutputStream(Paths.get(args[3]))) {
            out.write(header);
            out.write('\n');
            out.write(Base64.getEncoder().encode(signer.sign()));
            out.write('\n');
            packed.writeTo(out);
        }
    }
}
