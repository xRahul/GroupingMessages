package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ContentProvider;
import in.rahulja.groupingmessages.db.AppDatabase;
import in.rahulja.groupingmessages.db.ConfigDao;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.provider.ContactsContract;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = {24})
public class ExternalContentBridgeTest {

    @Before
    public void setUp() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
        f.setAccessible(true);
        DatabaseHelper inst = (DatabaseHelper) f.get(null);
        if (inst != null) {
            inst.close();
            f.set(null, null);
        }
        AppDatabase.get(context);
    }

    public static class MockContactsProvider extends ContentProvider {
        public int queryCount = 0;

        @Override
        public boolean onCreate() { return true; }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
            queryCount++;
            return new MatrixCursor(new String[]{
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            });
        }

        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
    }

    // SQLite-backed provider (I7): selection/sort/LIMIT run as real SQL with
    // bound args, so dropping "_id asc" from the production sortOrder changes
    // results. _id is a plain column (not INTEGER PRIMARY KEY) so table scans
    // follow insertion order, making tie-breaking observable.
    public static class MockSmsProvider extends ContentProvider {
        private android.database.sqlite.SQLiteDatabase db;
        int queryCount = 0;
        // Misbehaving-provider mode (I1): ignore selection, re-serve the same
        // first window on every query.
        boolean stickyWindow = false;

        private synchronized android.database.sqlite.SQLiteDatabase ensureDb() {
            if (db == null) {
                db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(":memory:", null);
                db.execSQL("CREATE TABLE " + DatabaseContract.Sms.TABLE_NAME + " ("
                    + DatabaseContract.Sms._ID + " INTEGER, "
                    + DatabaseContract.Sms.KEY_DATE + " INTEGER, "
                    + DatabaseContract.Sms.KEY_PERSON + " INTEGER, "
                    + DatabaseContract.Sms.KEY_READ + " INTEGER, "
                    + DatabaseContract.Sms.KEY_SEEN + " INTEGER, "
                    + DatabaseContract.Sms.KEY_SUBJECT + " TEXT, "
                    + DatabaseContract.Sms.KEY_BODY + " TEXT, "
                    + DatabaseContract.Sms.KEY_ADDRESS + " TEXT)");
            }
            return db;
        }

        void addRow(long id, long date, String body) {
            addRow(id, date, body, "+15551234567");
        }

        void addRow(long id, long date, String body, String address) {
            ContentValues values = new ContentValues();
            values.put(DatabaseContract.Sms._ID, id);
            values.put(DatabaseContract.Sms.KEY_DATE, date);
            values.put(DatabaseContract.Sms.KEY_PERSON, 0L);
            values.put(DatabaseContract.Sms.KEY_READ, 0L);
            values.put(DatabaseContract.Sms.KEY_SEEN, 0L);
            values.put(DatabaseContract.Sms.KEY_SUBJECT, "subject");
            values.put(DatabaseContract.Sms.KEY_BODY, body);
            if (address == null) {
                values.putNull(DatabaseContract.Sms.KEY_ADDRESS);
            } else {
                values.put(DatabaseContract.Sms.KEY_ADDRESS, address);
            }
            ensureDb().insert(DatabaseContract.Sms.TABLE_NAME, null, values);
        }

        @Override
        public boolean onCreate() { return true; }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                String[] selectionArgs, String sortOrder) {
            queryCount++;
            return ensureDb().query(DatabaseContract.Sms.TABLE_NAME, projection,
                stickyWindow ? null : selection,
                stickyWindow ? null : selectionArgs,
                null, null, sortOrder);
        }

        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { return null; }
        @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
    }

    private static MockSmsProvider registerSmsProvider() {
        MockSmsProvider provider = new MockSmsProvider();
        ShadowContentResolver.registerProviderInternal("sms", provider);
        return provider;
    }

    @Test
    public void testGetLatestSmsFromInbox_MoreThanOneBatchSharingOneDateMs() {
        MockSmsProvider provider = registerSmsProvider();
        long date = 1700000000000L;
        for (long id = 1; id <= 501; id++) {
            provider.addRow(id, date, "body-" + id);
        }

        Context context = RuntimeEnvironment.getApplication();
        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);

        assertEquals(501, result.size());
        for (int i = 0; i < 501; i++) {
            assertEquals(String.valueOf(i + 1L),
                result.get(i).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        }
    }

    @Test
    public void testGetLatestSmsFromInbox_DelayedRowOlderThanWatermarkWithinLookback() {
        MockSmsProvider provider = registerSmsProvider();
        long watermark = 1700000000000L;
        provider.addRow(1L, watermark - 3600000L, "delayed");
        provider.addRow(2L, watermark, "at-watermark");
        provider.addRow(3L, watermark + 1000L, "newer");
        provider.addRow(4L, watermark - 25L * 3600000L, "too-old");

        Context context = RuntimeEnvironment.getApplication();
        ConfigDao.put(context, "lastSmsTime", String.valueOf(watermark));

        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);
        List<String> ids = new ArrayList<>();
        for (Map<String, String> row : result) {
            ids.add(row.get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        }
        assertEquals(java.util.Arrays.asList("1", "2", "3"), ids);
        assertEquals(3, ExternalContentBridge.getLatestSmsFromInbox(context).size());
    }

    @Test
    public void testGetLatestSmsFromInbox_ExactlyOneFullBatch() {
        MockSmsProvider provider = registerSmsProvider();
        long date = 1700000000000L;
        for (long id = 1; id <= 500; id++) {
            provider.addRow(id, date, "body-" + id);
        }

        Context context = RuntimeEnvironment.getApplication();
        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);

        assertEquals(500, result.size());
        assertEquals("1", result.get(0).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        assertEquals("500", result.get(499).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
    }

    // I7 fidelity: rows inserted in reverse _id order must still come back in
    // _id-asc order across the batch boundary; dropping "_id asc" from the
    // production sortOrder makes the date-only sort follow insertion order
    // and this order assertion fails.
    @Test
    public void testGetLatestSmsFromInbox_SameDateRowsInIdOrderDespiteInsertOrder() {
        MockSmsProvider provider = registerSmsProvider();
        long date = 1700000000000L;
        for (long id = 501; id >= 1; id--) {
            provider.addRow(id, date, "body-" + id);
        }

        Context context = RuntimeEnvironment.getApplication();
        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);

        assertEquals(501, result.size());
        for (int i = 0; i < 501; i++) {
            assertEquals(String.valueOf(i + 1L),
                result.get(i).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        }
    }

    // I1: a provider ignoring selection re-serves the same window forever;
    // the batch loop must break when the new batch head does not advance
    // past the previous batch tail, returning the window exactly once.
    @Test(timeout = 20000)
    public void testGetLatestSmsFromInbox_StickyProviderTerminatesAndStoresWindowOnce() {
        MockSmsProvider provider = registerSmsProvider();
        provider.stickyWindow = true;
        long date = 1700000000000L;
        for (long id = 1; id <= 501; id++) {
            provider.addRow(id, date, "body-" + id);
        }

        Context context = RuntimeEnvironment.getApplication();
        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);

        assertEquals(500, result.size());
        assertEquals("1", result.get(0).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        assertEquals("500", result.get(499).get(DatabaseContract.Sms.KEY_PROVIDER_ID));
        assertTrue("provider must be re-queried at most twice before the guard stops the loop",
            provider.queryCount <= 2);
    }

    @Test
    public void testGetLatestSmsFromInbox_NullAddressRowSurvivesSyncPrep() {
        MockSmsProvider provider = registerSmsProvider();
        provider.addRow(1L, 1700000000000L, "no-address body", null);

        Context context = RuntimeEnvironment.getApplication();
        List<Map<String, String>> result = ExternalContentBridge.getLatestSmsFromInbox(context);

        assertEquals(1, result.size());
        assertEquals(null, result.get(0).get(DatabaseContract.Sms.KEY_ADDRESS));
        // Sync prep must tolerate the null address instead of wedging on NPE.
        in.rahulja.groupingmessages.vm.CategoriesViewModel
            .addSenderTypeToListOfSms(result);
        assertEquals(String.valueOf(DatabaseContract.Sms.SENDER_COMPANY),
            result.get(0).get(DatabaseContract.Sms.KEY_SENDER_TYPE));
    }

    // I5 memory shape: batches must be delivered to the consumer inside the
    // fetch loop (first callback after exactly one provider query), never
    // accumulated into one whole-inbox list before delivery.
    @Test
    public void testFetchLatestSmsInBatches_StreamsBatchesBeforeFetchingAll() {
        MockSmsProvider provider = registerSmsProvider();
        long date = 1700000000000L;
        for (long id = 1; id <= 1200; id++) {
            provider.addRow(id, date, "body-" + id);
        }
        java.util.List<Integer> batchSizes = new ArrayList<>();
        int[] queriesAtFirstCallback = {-1};
        int[] totalDelivered = {0};

        Context context = RuntimeEnvironment.getApplication();
        ExternalContentBridge.fetchLatestSmsInBatches(context, batch -> {
            if (queriesAtFirstCallback[0] < 0) {
                queriesAtFirstCallback[0] = provider.queryCount;
            }
            batchSizes.add(batch.size());
            totalDelivered[0] += batch.size();
        });

        assertEquals(java.util.Arrays.asList(500, 500, 200), batchSizes);
        assertEquals(1200, totalDelivered[0]);
        assertEquals("first batch must be delivered after the first provider query, "
            + "before the remaining windows are fetched", 1, queriesAtFirstCallback[0]);
    }

    // Regression guard: contacts permission revoked at query time degrades to
    // empty display names, never a crash (S2 graceful path).
    @Test
    public void testGetContactNames_PermissionRevokedReturnsEmptyNames() {
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY,
            new ContentProvider() {
                @Override public boolean onCreate() { return true; }
                @Override public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
                    throw new SecurityException("contacts permission revoked in test");
                }
                @Override public String getType(Uri uri) { return null; }
                @Override public Uri insert(Uri uri, ContentValues values) { return null; }
                @Override public int delete(Uri uri, String selection, String[] s) { return 0; }
                @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
            });
        Context context = RuntimeEnvironment.getApplication();
        Set<String> addresses = new HashSet<>();
        addresses.add("12345");
        java.util.Map<String, String> result =
            ExternalContentBridge.getContactNames(context, addresses);
        assertEquals(1, result.size());
        assertEquals("", result.get("12345"));
    }

    // AbstractCursor.moveToNext() is final; throw from getString on the
    // second row instead (3 getString calls per row in queryContactsBatch).
    static class ThrowingMidIterationCursor extends MatrixCursor {
        boolean closed;
        int reads;
        ThrowingMidIterationCursor() {
            super(new String[] {
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            });
            addRow(new Object[] {"12345", "12345", "Alice"});
            addRow(new Object[] {"67890", "67890", "Bob"});
        }
        @Override public String getString(int column) {
            if (++reads > 3) {
                throw new RuntimeException("mid-iteration boom");
            }
            return super.getString(column);
        }
        @Override public void close() {
            closed = true;
            super.close();
        }
    }

    // Regression guard: exception mid-iteration still closes the contacts
    // cursor (finally-close in ExternalContentBridge.queryContactsBatch).
    @Test
    public void testGetContactNames_CursorClosedOnMidIterationException() {
        final ThrowingMidIterationCursor cursor = new ThrowingMidIterationCursor();
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY,
            new ContentProvider() {
                @Override public boolean onCreate() { return true; }
                @Override public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
                    return cursor;
                }
                @Override public String getType(Uri uri) { return null; }
                @Override public Uri insert(Uri uri, ContentValues values) { return null; }
                @Override public int delete(Uri uri, String selection, String[] s) { return 0; }
                @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
            });
        Context context = RuntimeEnvironment.getApplication();
        Set<String> addresses = new HashSet<>();
        addresses.add("12345");
        addresses.add("67890");
        java.util.Map<String, String> result =
            ExternalContentBridge.getContactNames(context, addresses);
        assertTrue(cursor.closed);
        assertEquals("Alice", result.get("12345"));
        assertEquals("", result.get("67890"));
    }

    @Test
    public void testGetContactNames_BatchedQuery() {
        MockContactsProvider provider = new MockContactsProvider();
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider);

        Context context = RuntimeEnvironment.getApplication();
        Set<String> addresses = new HashSet<>();
        addresses.add("12345");
        addresses.add("67890");
        addresses.add("11111");

        ExternalContentBridge.getContactNames(context, addresses);

        // Expect 1 query for 3 addresses (batch size 50)
        assertEquals(1, provider.queryCount);
    }
}
