import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.util.*;
import java.util.jar.*;

class VerifyAndroidBundle {
    public static void main(String[] args) throws Exception {
        byte[] expected;
        try (var in = Files.newInputStream(Path.of(args[1]))) {
            expected = CertificateFactory.getInstance("X.509").generateCertificate(in).getEncoded();
        }
        int count = 0;
        Set<String> names = new HashSet<>();
        try (var jar = new JarFile(args[0], true)) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!names.add(entry.getName())) throw new SecurityException("Duplicate entry: " + entry.getName());
                if (entry.isDirectory()) continue;
                String name = entry.getName().toUpperCase(Locale.ROOT);
                if (name.equals("META-INF/MANIFEST.MF") || name.matches("META-INF/[^/]+\\.(SF|RSA|DSA|EC)") || name.matches("META-INF/SIG-[^/]+")) continue;
                try (var in = jar.getInputStream(entry)) { in.transferTo(OutputStream.nullOutputStream()); }
                var signers = entry.getCodeSigners();
                if (signers == null || signers.length != 1 || !Arrays.equals(expected, signers[0].getSignerCertPath().getCertificates().get(0).getEncoded()))
                    throw new SecurityException("Missing or unexpected signer: " + entry.getName());
                count++;
            }
        }
        if (count == 0 || !names.contains("base/manifest/AndroidManifest.xml") || !names.contains("BundleConfig.pb")) throw new SecurityException("Not a signed Android bundle");
        System.out.println("PASS: verified " + count + " signed bundle entries");
    }
}
