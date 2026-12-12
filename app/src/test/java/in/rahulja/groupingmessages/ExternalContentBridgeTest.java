package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.ContentProvider;
import in.rahulja.groupingmessages.db.AppDatabase;
import in.rahulja.groupingmessages.db.ConfigDao;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    public static class MockSmsProvider extends ContentProvider {
        static class Row {
            long id;
            long date;
            String body;

            Row(long id, long date, String body) {
                this.id = id;
                this.date = date;
                this.body = body;
            }
        }

        final List<Row> rows = new ArrayList<>();

        void addRow(long id, long date, String body) {
            rows.add(new Row(id, date, body));
        }

        @Override
        public boolean onCreate() { return true; }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                String[] selectionArgs, String sortOrder) {
            List<Row> filtered = new ArrayList<>(rows);
            if (selectionArgs != null && selectionArgs.length == 1) {
                long from = Long.parseLong(selectionArgs[0]);
                filtered.removeIf(r -> r.date < from);
            } else if (selectionArgs != null && selectionArgs.length == 3) {
                long afterDate = Long.parseLong(selectionArgs[0]);
                long afterId = Long.parseLong(selectionArgs[2]);
                filtered.removeIf(r -> !(r.date > afterDate
                    || (r.date == afterDate && r.id > afterId)));
            } else if (selection != null) {
                Matcher m = Pattern.compile("date\\s*>=\\s*(\\d+)").matcher(selection);
                if (m.find()) {
                    long from = Long.parseLong(m.group(1));
                    filtered.removeIf(r -> r.date < from);
                }
            }
            filtered.sort(Comparator.comparingLong((Row r) -> r.date).thenComparingLong(r -> r.id));
            int limit = Integer.MAX_VALUE;
            if (sortOrder != null) {
                Matcher lm = Pattern.compile("LIMIT\\s+(\\d+)").matcher(sortOrder);
                if (lm.find()) {
                    limit = Integer.parseInt(lm.group(1));
                }
            }
            if (filtered.size() > limit) {
                filtered = new ArrayList<>(filtered.subList(0, limit));
            }
            MatrixCursor cursor = new MatrixCursor(projection);
            for (Row r : filtered) {
                Object[] values = new Object[projection.length];
                for (int i = 0; i < projection.length; i++) {
                    switch (projection[i]) {
                        case DatabaseContract.Sms._ID: values[i] = r.id; break;
                        case DatabaseContract.Sms.KEY_DATE: values[i] = r.date; break;
                        case DatabaseContract.Sms.KEY_PERSON: values[i] = 0L; break;
                        case DatabaseContract.Sms.KEY_READ: values[i] = 0L; break;
                        case DatabaseContract.Sms.KEY_SEEN: values[i] = 0L; break;
                        case DatabaseContract.Sms.KEY_SUBJECT: values[i] = "subject"; break;
                        case DatabaseContract.Sms.KEY_BODY: values[i] = r.body; break;
                        case DatabaseContract.Sms.KEY_ADDRESS: values[i] = "+15551234567"; break;
                        default: values[i] = null; break;
                    }
                }
                cursor.addRow(values);
            }
            return cursor;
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
