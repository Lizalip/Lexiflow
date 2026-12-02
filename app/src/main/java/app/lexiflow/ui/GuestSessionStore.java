package app.lexiflow.ui;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypts the bearer at rest with an app-scoped Android Keystore key. */
final class GuestSessionStore {
    private static final String ALIAS = "lexiflow-r07-session";
    private static final int IV_BYTES = 12;
    private static final int TOKEN_BYTES = 43;
    private static final int TAG_BYTES = 16;
    private final AtomicFile file;
    private final byte[] origin;

    GuestSessionStore(Context context,String origin) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(),"guest-session.bin"));
        this.origin = origin.getBytes(StandardCharsets.UTF_8);
    }

    String read() throws IOException, GeneralSecurityException {
        byte[] record;
        try {
            record = file.readFully();
        } catch (FileNotFoundException missing) {
            return null;
        }
        if (record.length != IV_BYTES + TOKEN_BYTES + TAG_BYTES) throw new IOException("Invalid session record");
        var decrypt = Cipher.getInstance("AES/GCM/NoPadding");
        decrypt.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(8 * TAG_BYTES,record,0,IV_BYTES));
        decrypt.updateAAD(origin);
        String token = new String(decrypt.doFinal(record,IV_BYTES,record.length-IV_BYTES),StandardCharsets.US_ASCII);
        if (!GuestApi.validToken(token)) throw new IOException("Invalid session record");
        return token;
    }

    void write(String token) throws IOException, GeneralSecurityException {
        var encrypt = Cipher.getInstance("AES/GCM/NoPadding");
        encrypt.init(Cipher.ENCRYPT_MODE,key(true));
        encrypt.updateAAD(origin);
        byte[] ciphertext = encrypt.doFinal(token.getBytes(StandardCharsets.US_ASCII));
        byte[] iv = encrypt.getIV();
        if (iv.length != IV_BYTES) throw new GeneralSecurityException("Unexpected IV size");
        byte[] record = Arrays.copyOf(iv,iv.length+ciphertext.length);
        System.arraycopy(ciphertext,0,record,iv.length,ciphertext.length);
        var stream = file.startWrite();
        try {
            stream.write(record);
            file.finishWrite(stream);
        } catch (IOException failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    void delete() { file.delete(); }

    private static SecretKey key(boolean create) throws IOException, GeneralSecurityException {
        var keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        var key = keys.getKey(ALIAS,null);
        if (key instanceof SecretKey secret) return secret;
        if (!create) throw new GeneralSecurityException("Missing session key");
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }
}
