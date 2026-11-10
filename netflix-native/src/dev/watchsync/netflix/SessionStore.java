package dev.watchsync.netflix;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Account-session material stays in this app's Keystore-encrypted private file. */
final class SessionStore {
    static final String ALIAS="netflix-account-probe-session-v1";
    static final Object LOCK=new Object();
    final Context context;
    SessionStore(Context context){this.context=context;}
    SecretKey key()throws Exception{KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);if(!k.containsAlias(ALIAS)){KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());g.generateKey();}return (SecretKey)k.getKey(ALIAS,null);}
    File sessionFile(){return new File(context.getFilesDir(),"session.bin");}
    JSONObject load()throws Exception{synchronized(LOCK){File f=sessionFile();if(!f.exists())return new JSONObject();byte[] bytes=Files.readAllBytes(f.toPath());ByteBuffer b=ByteBuffer.wrap(bytes);if(b.remaining()<32||b.getInt()!=12)throw new SecurityException("Invalid session file");byte[] iv=new byte[12],encrypted=new byte[b.remaining()-12];b.get(iv);b.get(encrypted);Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,iv));return new JSONObject(new String(c.doFinal(encrypted),StandardCharsets.UTF_8));}}
    void save(JSONObject value)throws Exception{synchronized(LOCK){if(Thread.currentThread().isInterrupted())throw new InterruptedException();Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());byte[] iv=c.getIV(),data=c.doFinal(value.toString().getBytes(StandardCharsets.UTF_8));write(sessionFile(),ByteBuffer.allocate(4+iv.length+data.length).putInt(iv.length).put(iv).put(data).array());}}
    void clear(){synchronized(LOCK){new AtomicFile(sessionFile()).delete();new File(context.getFilesDir(),"status.json").delete();new File(context.getFilesDir(),"observations.json").delete();}}
    static void write(File target,byte[] value)throws Exception{AtomicFile f=new AtomicFile(target);FileOutputStream out=f.startWrite();try{out.write(value);f.finishWrite(out);}catch(Exception e){f.failWrite(out);throw e;}}
    static void status(Context c,JSONObject value)throws Exception{value.put("updated_at_epoch_ms",System.currentTimeMillis()).put("read_only",true).put("trakt_writes_enabled",false).put("mac_required",false).put("pid",android.os.Process.myPid());write(new File(c.getFilesDir(),"status.json"),value.toString(2).getBytes(StandardCharsets.UTF_8));}
}
