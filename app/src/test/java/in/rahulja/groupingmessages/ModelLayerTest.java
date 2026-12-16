package in.rahulja.groupingmessages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import android.database.MatrixCursor;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.mapping.CategoryMapper;
import in.rahulja.groupingmessages.data.mapping.ConfigEntryMapper;
import in.rahulja.groupingmessages.data.mapping.SmsMapper;
import in.rahulja.groupingmessages.model.Category;
import in.rahulja.groupingmessages.model.ConfigEntry;
import in.rahulja.groupingmessages.model.Sms;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class ModelLayerTest {

  private static final String[] CATEGORY_COLUMNS = {
    DatabaseContract.Category._ID,
    DatabaseContract.Category.KEY_NAME,
    DatabaseContract.Category.KEY_COLOR,
  };

  private static final String[] SMS_COLUMNS = {
    DatabaseContract.Sms._ID,
    DatabaseContract.Sms.KEY_CATEGORY_ID,
    DatabaseContract.Sms.KEY_DATE,
    DatabaseContract.Sms.KEY_VISIBILITY,
    DatabaseContract.Sms.KEY_READ,
    DatabaseContract.Sms.KEY_ADDRESS,
    DatabaseContract.Sms.KEY_BODY,
    DatabaseContract.Sms.KEY_SIMILAR_TO,
  };

  private static final String[] CONFIG_COLUMNS = {
    DatabaseContract.Config.KEY_NAME, DatabaseContract.Config.KEY_VALUE,
  };

  @Test
  public void categoryFromCursorMapsColumns() {
    MatrixCursor cursor = new MatrixCursor(CATEGORY_COLUMNS);
    cursor.addRow(new Object[] {7L, "promo", -65536});
    cursor.moveToFirst();

    Category category = CategoryMapper.fromCursor(cursor);

    assertEquals(7L, category.getId());
    assertEquals("promo", category.getName());
    assertEquals(-65536, category.getColor());
    assertFalse(cursor.isClosed());
  }

  @Test
  public void smsFromCursorMapsColumns() {
    MatrixCursor cursor = new MatrixCursor(SMS_COLUMNS);
    cursor.addRow(new Object[] {42L, 3L, 1699999999999L, 1, 0, "+91 98765 43210", "Hi there", 0L});
    cursor.moveToFirst();

    Sms sms = SmsMapper.fromCursor(cursor);

    assertEquals(42L, sms.getId());
    assertEquals(3L, sms.getCategoryId());
    assertEquals(1699999999999L, sms.getDate());
    assertEquals(1, sms.getVisibility());
    assertEquals(0, sms.getRead());
    assertEquals("+91 98765 43210", sms.getAddress());
    assertEquals("Hi there", sms.getBody());
    assertEquals(0L, sms.getSimilarTo());
    assertFalse(cursor.isClosed());
  }

  @Test
  public void configEntryFromCursorMapsColumns() {
    MatrixCursor cursor = new MatrixCursor(CONFIG_COLUMNS);
    cursor.addRow(new Object[] {"last_sync", "20260823"});
    cursor.moveToFirst();

    ConfigEntry entry = ConfigEntryMapper.fromCursor(cursor);

    assertEquals("last_sync", entry.getKey());
    assertEquals("20260823", entry.getValue());
    assertFalse(cursor.isClosed());
  }

  @Test
  public void categoryContentValuesRoundTrip() {
    Category original = new Category(7L, "promo", -65536);

    MatrixCursor cursor = new MatrixCursor(CATEGORY_COLUMNS);
    cursor.addRow(
        new Object[] {
          original.getId(),
          CategoryMapper.toContentValues(original).getAsString(DatabaseContract.Category.KEY_NAME),
          CategoryMapper.toContentValues(original)
              .getAsInteger(DatabaseContract.Category.KEY_COLOR),
        });
    cursor.moveToFirst();
    Category parsed = CategoryMapper.fromCursor(cursor);

    assertEquals(original.getId(), parsed.getId());
    assertEquals(original.getName(), parsed.getName());
    assertEquals(original.getColor(), parsed.getColor());
  }

  @Test
  public void smsContentValuesRoundTrip() {
    Sms original = new Sms(42L, 3L, 1699999999999L, 0, 1, "+91 98765 43210", "Hi there", 0L);

    MatrixCursor cursor = new MatrixCursor(SMS_COLUMNS);
    cursor.addRow(
        new Object[] {
          original.getId(),
          SmsMapper.toContentValues(original).getAsLong(DatabaseContract.Sms.KEY_CATEGORY_ID),
          SmsMapper.toContentValues(original).getAsLong(DatabaseContract.Sms.KEY_DATE),
          SmsMapper.toContentValues(original).getAsInteger(DatabaseContract.Sms.KEY_VISIBILITY),
          original.getRead(),
          SmsMapper.toContentValues(original).getAsString(DatabaseContract.Sms.KEY_ADDRESS),
          SmsMapper.toContentValues(original).getAsString(DatabaseContract.Sms.KEY_BODY),
          original.getSimilarTo(),
        });
    cursor.moveToFirst();
    Sms parsed = SmsMapper.fromCursor(cursor);

    assertEquals(original.getId(), parsed.getId());
    assertEquals(original.getCategoryId(), parsed.getCategoryId());
    assertEquals(original.getDate(), parsed.getDate());
    assertEquals(original.getVisibility(), parsed.getVisibility());
    assertEquals(original.getRead(), parsed.getRead());
    assertEquals(original.getAddress(), parsed.getAddress());
    assertEquals(original.getBody(), parsed.getBody());
    assertEquals(original.getSimilarTo(), parsed.getSimilarTo());
  }

  @Test
  public void fromCursorThrowsWhenColumnMissing() {
    MatrixCursor cursor =
        new MatrixCursor(
            new String[] {
              DatabaseContract.Sms._ID,
              DatabaseContract.Sms.KEY_CATEGORY_ID,
              DatabaseContract.Sms.KEY_DATE,
              DatabaseContract.Sms.KEY_VISIBILITY,
              DatabaseContract.Sms.KEY_ADDRESS,
            });
    cursor.addRow(new Object[] {42L, 3L, 1699999999999L, 1, "+91 98765 43210"});
    cursor.moveToFirst();

    try {
      SmsMapper.fromCursor(cursor);
      throw new AssertionError("expected missing body column to throw");
    } catch (IllegalArgumentException expected) {
      assertSame(IllegalArgumentException.class, expected.getClass());
    }
  }
}
