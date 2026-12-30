package cn.jingzhang.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 只在账本工作线程访问。数据库仅保留随机编号和经认证加密的记录。
 */
final class Vault extends SQLiteOpenHelper {
    private static final String KEY_NAME = "local.jingzhang.ledger.v1";
    private static final String KEY_STORE = "AndroidKeyStore";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int AUTH_TAG_BITS = 128;
    private static final int KEY_BITS = 256;
    private static final String ENVELOPE = "wrapped-key-v1";
    private static final String RULES_ID = "categories-v1";
    private static final String UNDO_PREFIX = "cleanup-v1-";

    private SecretKey dataKey;

    Vault(Context context) {
        super(context, "journal.db", null, 1, db -> {
            throw new IllegalStateException("账本无法校验，已停止写入");
        });
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE vault (id TEXT PRIMARY KEY NOT NULL, body BLOB NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("账本版本不兼容");
    }

    Book open() throws GeneralSecurityException, IOException, JSONException {
        SQLiteDatabase db = getWritableDatabase();
        dataKey = openKey(db);
        Book book = new Book();
        db.execSQL("CREATE TABLE IF NOT EXISTS preferences (id TEXT PRIMARY KEY NOT NULL, body BLOB NOT NULL)");
        try (Cursor saved = db.rawQuery("SELECT body FROM preferences WHERE id=?", new String[]{RULES_ID})) {
            if (saved.moveToFirst()) {
                byte[] clear = decrypt(dataKey, RULES_ID, saved.getBlob(0));
                JSONObject settings = new JSONObject(new String(clear, StandardCharsets.UTF_8));
                book.setRules(CategoryRules.decode(settings));
            }
        }
        try (Cursor rows = db.rawQuery("SELECT id,body FROM vault WHERE id<>?", new String[]{ENVELOPE})) {
            while (rows.moveToNext()) {
                String id = rows.getString(0);
                byte[] clear = decrypt(dataKey, id, rows.getBlob(1));
                Entry entry = decode(new JSONObject(new String(clear, StandardCharsets.UTF_8)));
                if (!id.equals(entry.getId())) {
                    throw new GeneralSecurityException("记录编号不符");
                }
                // 仅补充本次加载的展示依据，不迁移数据库，也不改变撤销快照。
                Categories.inferMissing(entry);
                book.put(entry);
            }
        }
        return book;
    }

    /**
     * 撤销信息只包含上次整理涉及的原记录，逐条加密，避免大批量整理产生过大的单行。
     */
    Map<String, Entry> readUndo() throws GeneralSecurityException, JSONException {
        Map<String, Entry> result = new LinkedHashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        String[] pattern = {UNDO_PREFIX + "%"};
        try (Cursor rows = db.rawQuery("SELECT id,body FROM preferences WHERE id LIKE ?", pattern)) {
            while (rows.moveToNext()) {
                String id = rows.getString(0);
                byte[] clear = decrypt(dataKey, id, rows.getBlob(1));
                Entry row = decode(new JSONObject(new String(clear, StandardCharsets.UTF_8)));
                if (!id.equals(UNDO_PREFIX + row.getId())) {
                    throw new GeneralSecurityException("撤销记录编号不符");
                }
                result.put(row.getId(), row);
            }
        }
        return result;
    }

    /**
     * 账目、分类规则和本次撤销信息一起提交。未传入撤销变更时保留上一批。
     */
    void save(Collection<Entry> changes, CategoryRules rules, Map<String, Entry> undo)
        throws GeneralSecurityException, JSONException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Entry entry : changes) {
                byte[] payload = encode(entry).toString().getBytes(StandardCharsets.UTF_8);
                put(db, entry.getId(), encrypt(dataKey, entry.getId(), payload));
            }
            if (rules != null) {
                byte[] payload = rules.encode().toString().getBytes(StandardCharsets.UTF_8);
                preference(db, RULES_ID, payload);
            }
            if (undo != null) {
                db.delete("preferences", "id LIKE ?", new String[]{UNDO_PREFIX + "%"});
                for (Entry row : undo.values()) {
                    byte[] payload = encode(row).toString().getBytes(StandardCharsets.UTF_8);
                    preference(db, UNDO_PREFIX + row.getId(), payload);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void preference(SQLiteDatabase db, String id, byte[] payload) throws GeneralSecurityException {
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("body", encrypt(dataKey, id, payload));
        db.replaceOrThrow("preferences", null, values);
    }

    private static void put(SQLiteDatabase db, String id, byte[] bytes) {
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("body", bytes);
        db.replaceOrThrow("vault", null, values);
    }

    private static SecretKey openKey(SQLiteDatabase db) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KEY_STORE);
        store.load(null);
        byte[] envelope = null;
        try (Cursor cursor = db.rawQuery("SELECT body FROM vault WHERE id=?", new String[]{ENVELOPE})) {
            if (cursor.moveToFirst()) {
                envelope = cursor.getBlob(0);
            }
        }
        SecretKey master = (SecretKey) store.getKey(KEY_NAME, null);
        if (envelope != null) {
            if (master == null) {
                throw new GeneralSecurityException("设备密钥不可用");
            }
            return new SecretKeySpec(decrypt(master, ENVELOPE, envelope), "AES");
        }
        try (Cursor cursor = db.rawQuery("SELECT id FROM vault LIMIT 1", null)) {
            if (cursor.moveToFirst()) {
                throw new GeneralSecurityException("设备密钥缺失，已保护原账本");
            }
        }
        if (master == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE);
            int purpose = KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT;
            generator.init(new KeyGenParameterSpec.Builder(KEY_NAME, purpose)
                .setKeySize(KEY_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
            master = generator.generateKey();
        }
        byte[] key = new byte[KEY_BITS / Byte.SIZE];
        new SecureRandom().nextBytes(key);
        try {
            put(db, ENVELOPE, encrypt(master, ENVELOPE, key));
            return new SecretKeySpec(key, "AES");
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] encrypt(SecretKey key, String id, byte[] value) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv.length != IV_BYTES) {
            throw new GeneralSecurityException("设备加密参数不可用");
        }
        byte[] encrypted = cipher.doFinal(value);
        byte[] combined = Arrays.copyOf(iv, iv.length + encrypted.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return combined;
    }

    private static byte[] decrypt(SecretKey key, String id, byte[] value) throws GeneralSecurityException {
        if (value.length < IV_BYTES + AUTH_TAG_BITS / Byte.SIZE) {
            throw new GeneralSecurityException("记录不完整");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(AUTH_TAG_BITS, value, 0, IV_BYTES));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(value, IV_BYTES, value.length - IV_BYTES);
    }

    private static JSONObject encode(Entry row) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", row.getId());
        json.put("time", row.getTime());
        json.put("cents", row.getCents());
        ForeignAmount original = row.getForeign();
        if (original != null) {
            JSONObject data = new JSONObject();
            data.put("currency", original.code());
            data.put("minor", original.minor());
            if (original.rate() != null) {
                data.put("rate", original.rate().toPlainString());
                data.put("date", original.date());
            }
            json.put("foreign", data);
        }
        json.put("kind", row.getKind().name());
        json.put("merchant", row.getMerchant());
        json.put("category", row.getCategory());
        json.put("details", row.details().encode());
        json.put("platform", row.getPlatform());
        json.put("channel", row.getChannel());
        json.put("account", row.getAccount());
        json.put("review", row.getReview());
        json.put("related", row.getRelated());
        json.put("edited", row.getEdited());
        json.put("ignored", row.getIgnored());
        if (!row.getDebitId().isEmpty()) {
            json.put("debitId", row.getDebitId());
        }
        Funding split = row.getFunding();
        if (split != null) {
            JSONObject data = new JSONObject();
            data.put("card", split.card());
            data.put("cents", split.cents());
            data.put("wallet", split.wallet());
            data.put("partId", split.partId());
            json.put("funding", data);
        }
        if (!row.separateParts().isEmpty()) {
            json.put("separateParts", new JSONArray(row.separateParts()));
        }
        JSONArray sources = new JSONArray();
        for (Source source : row.sources()) {
            sources.put(source.name());
        }
        json.put("sources", sources);
        json.put("signatures", new JSONArray(row.signatures()));
        return json;
    }

    private static Entry decode(JSONObject json) throws JSONException {
        Entry row = new Entry();
        row.setId(json.getString("id"));
        row.setTime(json.getLong("time"));
        row.setCents(json.isNull("cents") ? null : json.getLong("cents"));
        JSONObject foreign = json.optJSONObject("foreign");
        if (foreign != null) {
            java.math.BigDecimal rate = foreign.isNull("rate") ? null
                : new java.math.BigDecimal(foreign.getString("rate"));
            row.setForeign(new ForeignAmount(foreign.getString("currency"), foreign.getLong("minor"),
                rate, foreign.optString("date", "")));
        }
        row.setKind(Entry.Kind.valueOf(json.getString("kind")));
        row.setMerchant(json.getString("merchant"));
        row.setCategory(json.getString("category"));
        row.setPlatform(json.getString("platform"));
        row.setChannel(json.getString("channel"));
        row.setAccount(json.getString("account"));
        row.setReview(json.getString("review"));
        row.setRelated(json.getString("related"));
        row.setEdited(json.getBoolean("edited"));
        row.setIgnored(json.getBoolean("ignored"));
        row.setDebitId(json.optString("debitId", ""));
        JSONObject details = json.optJSONObject("details");
        row.details().restore(row, details);
        if (details == null && !row.getIgnored()) {
            Categories.infer(row, "", "");
        }
        JSONObject split = json.optJSONObject("funding");
        if (split != null) {
            Long paid = split.isNull("cents") ? null : split.getLong("cents");
            Funding funding = new Funding(split.getString("card"), paid, split.getString("wallet"),
                split.getString("partId"));
            if (!funding.validFor(row)) {
                throw new JSONException("组合支付金额与账目不符");
            }
            row.setFunding(funding);
        }
        JSONArray separate = json.optJSONArray("separateParts");
        if (separate != null) {
            for (int i = 0; i < separate.length(); i++) {
                row.separateParts().add(separate.getString(i));
            }
        }
        JSONArray sources = json.getJSONArray("sources");
        for (int i = 0; i < sources.length(); i++) {
            row.sources().add(Source.valueOf(sources.getString(i)));
        }
        JSONArray ids = json.getJSONArray("signatures");
        for (int i = 0; i < ids.length(); i++) {
            row.signatures().add(ids.getString(i));
        }
        return row;
    }
}
