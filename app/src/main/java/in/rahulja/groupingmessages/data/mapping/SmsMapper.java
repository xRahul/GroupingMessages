package in.rahulja.groupingmessages.data.mapping;

import android.content.ContentValues;
import android.database.Cursor;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.model.Sms;

public final class SmsMapper {

  private SmsMapper() {}

  public static Sms fromCursor(Cursor cursor) {
    int simScoreIndex = cursor.getColumnIndex(DatabaseContract.Sms.KEY_SIM_SCORE);
    float simScore = simScoreIndex >= 0 ? cursor.getFloat(simScoreIndex) : 0.0f;
    return new Sms(
        cursor.getLong(cursor.getColumnIndexOrThrow(DatabaseContract.Sms._ID)),
        cursor.getLong(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_CATEGORY_ID)),
        cursor.getLong(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_DATE)),
        cursor.getInt(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_VISIBILITY)),
        cursor.getInt(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_READ)),
        cursor.getString(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_ADDRESS)),
        cursor.getString(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_BODY)),
        cursor.getLong(cursor.getColumnIndexOrThrow(DatabaseContract.Sms.KEY_SIMILAR_TO)),
        simScore);
  }

  public static ContentValues toContentValues(Sms sms) {
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Sms.KEY_CATEGORY_ID, sms.getCategoryId());
    values.put(DatabaseContract.Sms.KEY_DATE, sms.getDate());
    values.put(DatabaseContract.Sms.KEY_VISIBILITY, sms.getVisibility());
    values.put(DatabaseContract.Sms.KEY_ADDRESS, sms.getAddress());
    values.put(DatabaseContract.Sms.KEY_BODY, sms.getBody());
    return values;
  }
}
