package in.rahulja.groupingmessages.data.mapping;

import android.database.Cursor;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.model.ConfigEntry;

public final class ConfigEntryMapper {

  private ConfigEntryMapper() {}

  public static ConfigEntry fromCursor(Cursor cursor) {
    return new ConfigEntry(
        cursor.getString(cursor.getColumnIndexOrThrow(DatabaseContract.Config.KEY_NAME)),
        cursor.getString(cursor.getColumnIndexOrThrow(DatabaseContract.Config.KEY_VALUE)));
  }
}
