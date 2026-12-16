package in.rahulja.groupingmessages.data.provider;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.util.Log;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SuppressWarnings("WeakerAccess")
public class ExternalContentBridge {

  private static final String LAST_SMS_TIME_CONFIG = "lastSmsTime";
  private static final String SMS_URI_INBOX = "content://sms/inbox";
  private static final String GM_CURSOR = "GM/cursor";
  private static final String CURSOR_IS_NULL = "Cursor is null: ";
  private static final int MAX_SMS_PER_SYNC = 500;
  // Overlap window re-scanned each sync so a row that appears in the provider
  // late (old date) is still picked up; dedupe makes the re-scan idempotent.
  private static final long OVERLAP_LOOKBACK_MS = 24L * 60 * 60 * 1000;

  private ExternalContentBridge() {
    // empty constructor
  }

  /** Receives one bounded inbox batch (at most MAX_SMS_PER_SYNC rows) per call. */
  public interface BatchConsumer {
    void onBatch(List<Map<String, String>> batch);
  }

  public static List<Map<String, String>> getLatestSmsFromInbox(Context context) {
    List<Map<String, String>> latestSms = new ArrayList<>();
    fetchLatestSmsInBatches(context, batch -> latestSms.addAll(batch));
    return latestSms;
  }

  /**
   * Streams the inbox window to {@code consumer} one batch at a time inside the fetch loop, so sync
   * callers can train+store each batch before the next window is fetched and memory stays bounded
   * by one batch instead of the whole inbox. Batch-head progress guard: a provider that ignores
   * selection/sort re-serves the same window; when a new batch head does not advance past the
   * previous batch tail the loop stops instead of wedging.
   */
  public static void fetchLatestSmsInBatches(Context context, BatchConsumer consumer) {

    long lastSmsTime = ConfigDao.getLong(context, LAST_SMS_TIME_CONFIG, 0L);

    Uri uri = Uri.parse(SMS_URI_INBOX);
    String[] projection =
        new String[] {
          DatabaseContract.Sms._ID,
          DatabaseContract.Sms.KEY_DATE,
          DatabaseContract.Sms.KEY_PERSON,
          DatabaseContract.Sms.KEY_READ,
          DatabaseContract.Sms.KEY_SEEN,
          DatabaseContract.Sms.KEY_SUBJECT,
          DatabaseContract.Sms.KEY_BODY,
          DatabaseContract.Sms.KEY_ADDRESS,
        };
    long windowStart = lastSmsTime > OVERLAP_LOOKBACK_MS ? lastSmsTime - OVERLAP_LOOKBACK_MS : 0L;
    Log.d("GM/searchString", DatabaseContract.Sms.KEY_DATE + " >= " + windowStart);

    long firstInboxSmsId = -1;
    long firstInboxSmsDate = 0;
    long totalDelivered = 0;
    long lastBatchDate = 0;
    long lastBatchId = -1;
    boolean firstBatch = true;
    long prevBatchDate = 0;
    long prevBatchId = -1;
    boolean hasPrevBatch = false;
    while (true) {
      String selection;
      String[] selectionArgs;
      if (firstBatch) {
        selection = DatabaseContract.Sms.KEY_DATE + " >= ?";
        selectionArgs = new String[] {String.valueOf(windowStart)};
      } else {
        selection =
            "("
                + DatabaseContract.Sms.KEY_DATE
                + " > ? OR ("
                + DatabaseContract.Sms.KEY_DATE
                + " = ? AND "
                + DatabaseContract.Sms._ID
                + " > ?))";
        selectionArgs =
            new String[] {
              String.valueOf(lastBatchDate),
              String.valueOf(lastBatchDate),
              String.valueOf(lastBatchId)
            };
      }
      String sortOrder =
          DatabaseContract.Sms.KEY_DATE
              + " asc, "
              + DatabaseContract.Sms._ID
              + " asc LIMIT "
              + MAX_SMS_PER_SYNC;

      List<Map<String, String>> batch = new ArrayList<>();
      int batchCount = 0;
      try (Cursor cursor =
          context
              .getContentResolver()
              .query(uri, projection, selection, selectionArgs, sortOrder)) {
        if (cursor == null || !cursor.moveToFirst()) {
          if (firstBatch) {
            Log.e(GM_CURSOR, CURSOR_IS_NULL + "getLatestSmsFromInbox");
          }
          break;
        }
        int indexId = cursor.getColumnIndexOrThrow(DatabaseContract.Sms._ID);
        int indexDate = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_DATE);
        int indexPerson = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_PERSON);
        int indexRead = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_READ);
        int indexSeen = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_SEEN);
        int indexSubject = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_SUBJECT);
        int indexBody = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_BODY);
        int indexAddress = cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_ADDRESS);
        Map<String, String> smsTemp;

        while (!cursor.isAfterLast() && batchCount < MAX_SMS_PER_SYNC) {

          long providerId = cursor.getLong(indexId);
          long longDate = cursor.getLong(indexDate);
          if (batchCount == 0
              && hasPrevBatch
              && (longDate < prevBatchDate
                  || (longDate == prevBatchDate && providerId <= prevBatchId))) {
            break;
          }
          long longPerson = cursor.getLong(indexPerson);
          long longRead = cursor.getLong(indexRead);
          long longSeen = cursor.getLong(indexSeen);
          String strSubject = cursor.getString(indexSubject);
          String strBody = cursor.getString(indexBody);
          String strAddress = cursor.getString(indexAddress);

          smsTemp = new HashMap<>();
          smsTemp.put(DatabaseContract.Sms.KEY_PROVIDER_ID, String.valueOf(providerId));
          smsTemp.put(DatabaseContract.Sms.KEY_DATE, String.valueOf(longDate));
          smsTemp.put(DatabaseContract.Sms.KEY_PERSON, String.valueOf(longPerson));
          smsTemp.put(DatabaseContract.Sms.KEY_READ, String.valueOf(longRead));
          smsTemp.put(DatabaseContract.Sms.KEY_SEEN, String.valueOf(longSeen));
          smsTemp.put(DatabaseContract.Sms.KEY_SUBJECT, strSubject);
          smsTemp.put(DatabaseContract.Sms.KEY_BODY, strBody);
          smsTemp.put(DatabaseContract.Sms.KEY_ADDRESS, strAddress);

          batch.add(smsTemp);
          if (totalDelivered + batchCount == 0) {
            firstInboxSmsId = providerId;
            firstInboxSmsDate = longDate;
          }
          lastBatchDate = longDate;
          lastBatchId = providerId;
          batchCount++;
          cursor.moveToNext();
        }
      }
      if (!batch.isEmpty() && consumer != null) {
        consumer.onBatch(batch);
      }
      totalDelivered += batchCount;
      if (batchCount < MAX_SMS_PER_SYNC) {
        break;
      }
      prevBatchDate = lastBatchDate;
      prevBatchId = lastBatchId;
      hasPrevBatch = true;
      firstBatch = false;
    }

    Log.i("GM/inboxSmsCount", String.valueOf(totalDelivered));
    if (firstInboxSmsId != -1) {
      Log.i("GM/anInboxSms", "id=" + firstInboxSmsId + " date=" + firstInboxSmsDate);
    }
  }

  public static Map<String, String> getContactNames(Context context, Set<String> addressSet) {
    Map<String, String> contactList = new HashMap<>();
    if (addressSet == null || addressSet.isEmpty()) {
      return contactList;
    }

    // Initialize map with empty strings
    Map<String, List<String>> normalizedToOriginals = new HashMap<>();
    List<String> chunkOriginals = new ArrayList<>();
    List<String> chunkNormalized = new ArrayList<>();

    for (String phoneNumber : addressSet) {
      if (phoneNumber == null || phoneNumber.isEmpty()) {
        continue;
      }
      contactList.put(phoneNumber, "");
      String normalized = android.telephony.PhoneNumberUtils.normalizeNumber(phoneNumber);
      if (normalized != null && !normalized.isEmpty()) {
        if (!normalizedToOriginals.containsKey(normalized)) {
          normalizedToOriginals.put(normalized, new ArrayList<>());
        }
        normalizedToOriginals.get(normalized).add(phoneNumber);
      }
    }

    List<String> allOriginals = new ArrayList<>();
    for (String address : addressSet) {
      if (address != null && !address.isEmpty()) {
        allOriginals.add(address);
      }
    }
    int batchSize = 50;

    for (int i = 0; i < allOriginals.size(); i += batchSize) {
      chunkOriginals.clear();
      chunkNormalized.clear();

      int end = Math.min(i + batchSize, allOriginals.size());
      for (int j = i; j < end; j++) {
        String original = allOriginals.get(j);
        chunkOriginals.add(original);
        String normalized = android.telephony.PhoneNumberUtils.normalizeNumber(original);
        if (normalized != null && !normalized.isEmpty()) {
          chunkNormalized.add(normalized);
        }
      }

      queryContactsBatch(
          context, contactList, chunkOriginals, chunkNormalized, normalizedToOriginals);
    }

    return contactList;
  }

  private static void queryContactsBatch(
      Context context,
      Map<String, String> contactList,
      List<String> originals,
      List<String> normalized,
      Map<String, List<String>> normalizedToOriginals) {

    if (originals.isEmpty()) {
      return;
    }

    StringBuilder selection = new StringBuilder();
    List<String> args = new ArrayList<>();

    // data1 (NUMBER) IN (...)
    selection.append(ContactsContract.CommonDataKinds.Phone.NUMBER).append(" IN (");
    for (int k = 0; k < originals.size(); k++) {
      selection.append("?");
      if (k < originals.size() - 1) {
        selection.append(",");
      }
      args.add(originals.get(k));
    }
    selection.append(")");

    // OR data4 (NORMALIZED_NUMBER) IN (...)
    if (!normalized.isEmpty()) {
      selection
          .append(" OR ")
          .append(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
          .append(" IN (");
      for (int k = 0; k < normalized.size(); k++) {
        selection.append("?");
        if (k < normalized.size() - 1) {
          selection.append(",");
        }
        args.add(normalized.get(k));
      }
      selection.append(")");
    }

    Cursor cursor = null;
    try {
      cursor =
          context
              .getContentResolver()
              .query(
                  ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                  new String[] {
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                  },
                  selection.toString(),
                  args.toArray(new String[0]),
                  null);

      if (cursor != null) {
        int idxNumber = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER);
        int idxNormalized =
            cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER);
        int idxName =
            cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);

        while (cursor.moveToNext()) {
          String name = cursor.getString(idxName);
          String number = cursor.getString(idxNumber);
          String norm = idxNormalized != -1 ? cursor.getString(idxNormalized) : null;

          if (name == null || name.isEmpty()) {
            continue;
          }

          // Check direct match
          if (number != null && contactList.containsKey(number)) {
            contactList.put(number, name);
          }

          // Check normalized match
          if (norm != null && normalizedToOriginals.containsKey(norm)) {
            for (String orig : normalizedToOriginals.get(norm)) {
              contactList.put(orig, name);
            }
          }
        }
      }
    } catch (Exception e) {
      Log.e("GM/ExternalContent", "Error querying contacts", e);
    } finally {
      if (cursor != null && !cursor.isClosed()) {
        cursor.close();
      }
    }
  }
}
