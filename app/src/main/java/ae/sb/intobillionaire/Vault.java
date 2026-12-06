package ae.sb.intobillionaire;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Local encrypted storage.
 * - Records: AES-256-GCM, key generated and held inside Android Keystore (never exported).
 * - PIN: PBKDF2-HMAC-SHA256 with a random salt; only the hash is stored. Failed attempts are throttled.
 */
class Vault {
    private static final String ALIAS = "sb_vault_key";
    private static final int PIN_ITER = 60000;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final File dataFile;
    private boolean unlocked = false;
    private boolean dialogOpen = false;

    Vault(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("sb_vault", Context.MODE_PRIVATE);
        dataFile = new File(c.getFilesDir(), "sb_data.enc");
    }

    boolean isUnlocked() { return unlocked; }

    void lock() {
        if (dialogOpen) return; // a system permission dialog is on top of the app
        unlocked = false;
    }

    void keepUnlockedDuringDialog() { dialogOpen = true; }

    void allowUnlockOnce() { dialogOpen = false; }

    boolean hasPin() { return prefs.contains("pin_hash"); }

    synchronized boolean setPin(String pin) {
        if (pin == null || !pin.matches("\\d{4,6}")) return false;
        if (hasPin() && !unlocked) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] h = pbkdf2(pin.toCharArray(), salt, PIN_ITER, 32);
        if (h == null) return false;
        prefs.edit()
                .putString("pin_hash", b64(h))
                .putString("pin_salt", b64(salt))
                .putInt("fails", 0).putLong("lock_until", 0).apply();
        unlocked = true;
        return true;
    }

    /** @return 0 if correct, -1 if wrong, or seconds to wait if throttled. */
    synchronized long verifyPin(String pin) {
        long now = System.currentTimeMillis();
        long until = prefs.getLong("lock_until", 0);
        if (until > now) return (until - now + 999) / 1000;
        if (!hasPin() || pin == null) return -1;
        byte[] salt = unb64(prefs.getString("pin_salt", ""));
        byte[] want = unb64(prefs.getString("pin_hash", ""));
        byte[] got = pbkdf2(pin.toCharArray(), salt, PIN_ITER, 32);
        if (got != null && MessageDigest.isEqual(want, got)) {
            prefs.edit().putInt("fails", 0).putLong("lock_until", 0).apply();
            unlocked = true;
            dialogOpen = false;
            return 0;
        }
        int fails = prefs.getInt("fails", 0) + 1;
        SharedPreferences.Editor e = prefs.edit().putInt("fails", fails);
        if (fails >= 5) {
            long secs = 30L << Math.min(6, fails - 5); // 30s, 60s, 120s ... up to 32 min
            e.putLong("lock_until", now + secs * 1000);
            e.apply();
            return secs;
        }
        e.apply();
        return -1;
    }

    synchronized String load() {
        if (!unlocked || !dataFile.exists()) return "";
        try (FileInputStream in = new FileInputStream(dataFile)) {
            byte[] all = new byte[(int) dataFile.length()];
            int off = 0, r;
            while (off < all.length && (r = in.read(all, off, all.length - off)) > 0) off += r;
            byte[] iv = Arrays.copyOfRange(all, 0, 12);
            byte[] ct = Arrays.copyOfRange(all, 12, all.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    synchronized boolean save(String json) {
        if (!unlocked || json == null) return false;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(json.getBytes(StandardCharsets.UTF_8));
            File tmp = new File(dataFile.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(iv);
                out.write(ct);
                out.getFD().sync();
            }
            return tmp.renameTo(dataFile);
        } catch (Exception e) {
            return false;
        }
    }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    /* ---- password-protected backup text: "SB1:" + base64(salt16 | iv12 | ciphertext) ---- */
    static String passwordEncrypt(String password, String plain) {
        try {
            if (password == null || password.length() < 8) return "";
            SecureRandom r = new SecureRandom();
            byte[] salt = new byte[16], iv = new byte[12];
            r.nextBytes(salt);
            r.nextBytes(iv);
            SecretKeySpec k = new SecretKeySpec(pbkdf2(password.toCharArray(), salt, 120000, 32), "AES");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[16 + 12 + ct.length];
            System.arraycopy(salt, 0, all, 0, 16);
            System.arraycopy(iv, 0, all, 16, 12);
            System.arraycopy(ct, 0, all, 28, ct.length);
            return "SB1:" + b64(all);
        } catch (Exception e) {
            return "";
        }
    }

    static String passwordDecrypt(String password, String text) {
        try {
            if (text == null || !text.startsWith("SB1:")) return "";
            byte[] all = unb64(text.substring(4).trim());
            byte[] salt = Arrays.copyOfRange(all, 0, 16), iv = Arrays.copyOfRange(all, 16, 28), ct = Arrays.copyOfRange(all, 28, all.length);
            SecretKeySpec k = new SecretKeySpec(pbkdf2(password.toCharArray(), salt, 120000, 32), "AES");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] pbkdf2(char[] pw, byte[] salt, int iter, int len) {
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(new PBEKeySpec(pw, salt, iter, len * 8)).getEncoded();
        } catch (Exception e) {
            return null;
        }
    }

    private static String b64(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }

    private static byte[] unb64(String s) { return Base64.decode(s, Base64.NO_WRAP); }
}
