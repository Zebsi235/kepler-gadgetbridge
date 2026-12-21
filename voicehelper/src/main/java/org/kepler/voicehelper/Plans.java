package org.kepler.voicehelper;

import android.app.KeyguardManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.util.Base64;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import javax.net.ssl.*;
import org.json.*;

public final class Plans extends ContentProvider {
    static final String KEY = "voice-client";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("relay",Context.MODE_PRIVATE); }
    static KeyStore keys() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }

    private static X509Certificate cert(String value) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(Base64.decode(value,Base64.DEFAULT)));
    }

    // One TLS connection, one length-prefixed UTF-8 object each way. The bootstrap
    // code pins the computer before the phone discloses its single-use secret.
    static JSONObject exchange(Context c, String address, String pin, JSONObject request, boolean pair) throws Exception {
        if (!address.matches("[0-9.]{7,15}") || !InetAddress.getByName(address).isSiteLocalAddress())
            throw new IOException();
        X509TrustManager trust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain,String type) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
                try {
                    chain[0].checkValidity();
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (MessageDigest.isEqual(digest,Base64.decode(pin,Base64.URL_SAFE | Base64.NO_PADDING))) return;
                } catch (Exception ignored) { }
                throw new CertificateException();
            }
        };
        KeyManager[] managers = null;
        if (!pair) {
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(keys(),null);
            managers = factory.getKeyManagers();
        }
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(managers,new TrustManager[]{trust},null);
        try (SSLSocket socket = (SSLSocket) ssl.getSocketFactory().createSocket()) {
            socket.connect(new InetSocketAddress(address,8471),1000);
            socket.setSoTimeout(1800);
            socket.startHandshake();
            if (!pair && (c.getSystemService(KeyguardManager.class).isKeyguardLocked()
                    || request.getLong("expires") <= System.currentTimeMillis())) throw new IOException();
            byte[] data = request.toString().getBytes(StandardCharsets.UTF_8);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(data.length);
            out.write(data);
            out.flush();
            socket.setSoTimeout(pair ? 3000 : (int)Math.max(1,Math.min(9000,request.getLong("expires")-System.currentTimeMillis())));
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int count = in.readInt();
            if (count < 2 || count > 8192) throw new IOException();
            byte[] bytes = new byte[count];
            in.readFully(bytes);
            return new JSONObject(new String(bytes,StandardCharsets.UTF_8));
        }
    }

    static void pair(Context c,String code) throws Exception {
        String[] parts = code.split(" ");
        if (parts.length != 3 || parts[1].length() != 43 || parts[2].length() != 32) throw new IOException();
        JSONObject response = exchange(c,parts[0],parts[1],new JSONObject().put("pair",parts[2]),true);
        byte[] der = Base64.decode(response.getString("key"),Base64.DEFAULT);
        try {
            PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
            keys().setKeyEntry(KEY,key,null,new java.security.cert.Certificate[]{cert(response.getString("cert"))});
        } finally { Arrays.fill(der,(byte)0); }
        prefs(c).edit().putString("address",parts[0]).putString("pin",parts[1])
                .putString("routes",response.getJSONArray("routes").toString()).commit();
    }

    @Override public Bundle call(String method,String arg,Bundle data) {
        Context c = getContext();
        PackageManager pm = c.getPackageManager();
        String pkg = getCallingPackage();
        if (!("nodomain.freeyourgadget.gadgetbridge.voice".equals(pkg) || "nodomain.freeyourgadget.gadgetbridge".equals(pkg))
                || pm.checkSignatures(android.os.Process.myUid(), Binder.getCallingUid()) != PackageManager.SIGNATURE_MATCH)
            throw new SecurityException();
        try {
            if (!keys().containsAlias(KEY)) return null;
            SharedPreferences p = prefs(c);
            Bundle result = new Bundle();
            ArrayList<String> routes = new ArrayList<>();
            JSONArray names = new JSONArray(p.getString("routes","[]"));
            for (int i = 0; i < names.length(); ++i) routes.add(names.getString(i));
            if ("routes".equals(method)) {
                result.putStringArrayList("routes",routes);
                return result;
            }
            if (!"plan".equals(method) || !routes.contains(data.getString("route"))) return null;
            JSONObject request = new JSONObject();
            for (String key : new String[]{"id","route","language","words"}) request.put(key,data.getString(key));
            request.put("expires",data.getLong("expires"));
            request.put("allowed",new JSONArray(data.getStringArrayList("allowed")));
            JSONObject response = exchange(c,p.getString("address",""),p.getString("pin",""),request,false);
            if (response.length() != 3 || !response.getString("id").equals(data.getString("id"))) return null;
            for (String key : new String[]{"id","action","answer"}) result.putString(key,response.getString(key));
            return result;
        } catch (Exception ignored) { return null; }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri u,String[] p,String s,String[] args,String order) { return null; }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String s,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String s,String[] a) { throw new UnsupportedOperationException(); }
}
