package in.rahulja.groupingmessages.data.mapping;

import android.content.ContentValues;
import android.database.Cursor;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.model.Category;

public final class CategoryMapper {

  private CategoryMapper() {}

  public static Category fromCursor(Cursor cursor) {
    return new Category(
        cursor.getLong(cursor.getColumnIndexOrThrow(DatabaseContract.Category._ID)),
        cursor.getString(cursor.getColumnIndexOrThrow(DatabaseContract.Category.KEY_NAME)),
        cursor.getInt(cursor.getColumnIndexOrThrow(DatabaseContract.Category.KEY_COLOR)));
  }

  public static ContentValues toContentValues(Category category) {
    ContentValues values = new ContentValues();
    values.put(DatabaseContract.Category.KEY_NAME, category.getName());
    values.put(DatabaseContract.Category.KEY_COLOR, category.getColor());
    return values;
  }
}
