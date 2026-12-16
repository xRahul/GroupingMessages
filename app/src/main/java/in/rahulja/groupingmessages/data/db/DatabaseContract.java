package in.rahulja.groupingmessages.data.db;

import android.provider.BaseColumns;

public final class DatabaseContract {

  public static final int DATABASE_VERSION = 4;
  public static final String DATABASE_NAME = "groupMessage.db";
  private static final String TEXT_TYPE = " TEXT";
  private static final String INTEGER_TYPE = " INTEGER";
  private static final String FLOAT_TYPE = " REAL";
  private static final String TIME_TYPE = " DATETIME";
  private static final String DEFAULT = " DEFAULT";
  private static final String CURRENT_TIMESTAMP = " CURRENT_TIMESTAMP";
  private static final String COMMA_SEP = ",";
  private static final String COLUMN_CREATED_AT = "created_at";
  private static final String COLUMN_UPDATED_AT = "updated_at";
  private static final String PRIMARY_KEY = " PRIMARY KEY";
  private static final String CREATE_TABLE_PREFIX = "CREATE TABLE ";
  private static final String DROP_TABLE_IF_EXISTS = "DROP TABLE IF EXISTS ";
  private static final String CANT_INSTANTIATE_CLASS = "Can't instantiate class";
  private static final String CREATE_TRIGGER_FORMAT =
      "CREATE TRIGGER %s_update_at_trigger AFTER UPDATE ON %s FOR EACH ROW BEGIN UPDATE %s  SET %s = %s WHERE %s = old.%s; END";
  private static final String ALTER_TABLE_ADD_COLUMN = "ALTER TABLE %s ADD %s %s %s %s";

  // To prevent someone from accidentally instantiating the contract class,
  // make the constructor private.
  private DatabaseContract() {}

  public abstract static class Config implements BaseColumns {
    public static final String TABLE_NAME = "config";
    public static final String KEY_NAME = "name";

    /** The default sort order for this table */
    public static final String DEFAULT_SORT_ORDER = KEY_NAME + " ASC";

    public static final String KEY_VALUE = "value";
    public static final String DELETE_TABLE = DROP_TABLE_IF_EXISTS + TABLE_NAME;
    public static final String KEY_CREATED_AT = COLUMN_CREATED_AT;
    public static final String KEY_UPDATED_AT = COLUMN_UPDATED_AT;
    public static final String CREATE_TABLE =
        CREATE_TABLE_PREFIX
            + TABLE_NAME
            + " ("
            + _ID
            + INTEGER_TYPE
            + PRIMARY_KEY
            + COMMA_SEP
            + KEY_NAME
            + TEXT_TYPE
            + " not null unique "
            + COMMA_SEP
            + KEY_VALUE
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_CREATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + COMMA_SEP
            + KEY_UPDATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + " )";
    public static final String UPDATE_AT_TRIGGER =
        String.format(
            CREATE_TRIGGER_FORMAT,
            TABLE_NAME,
            TABLE_NAME,
            TABLE_NAME,
            KEY_UPDATED_AT,
            CURRENT_TIMESTAMP,
            _ID,
            _ID);

    // Config columns unchanged v1..v4 (onCreate/onUpgrade history).
    /** Array of all the columns. Makes for cleaner code */
    public static final String[] KEY_ARRAY = {
      _ID, KEY_NAME, KEY_VALUE, KEY_CREATED_AT, KEY_UPDATED_AT
    };

    private Config() {
      throw new IllegalAccessError(CANT_INSTANTIATE_CLASS);
    }
  }

  public abstract static class Category implements BaseColumns {
    public static final String TABLE_NAME = "category";
    public static final String KEY_NAME = "name";
    public static final String KEY_COLOR = "color";
    public static final String KEY_VISIBILITY = "visibility";

    /** The default sort order for this table */
    public static final String DEFAULT_SORT_ORDER = KEY_NAME + " ASC";

    public static final String DELETE_TABLE = DROP_TABLE_IF_EXISTS + TABLE_NAME;
    public static final String KEY_CREATED_AT = COLUMN_CREATED_AT;
    public static final String KEY_UPDATED_AT = COLUMN_UPDATED_AT;
    public static final String CREATE_TABLE =
        DatabaseContract.CREATE_TABLE_PREFIX
            + TABLE_NAME
            + " ("
            + _ID
            + INTEGER_TYPE
            + PRIMARY_KEY
            + COMMA_SEP
            + KEY_NAME
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_COLOR
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_VISIBILITY
            + INTEGER_TYPE
            + DEFAULT
            + " 1"
            + COMMA_SEP
            + KEY_CREATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + COMMA_SEP
            + KEY_UPDATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + " )";
    public static final String UPDATE_AT_TRIGGER =
        String.format(
            CREATE_TRIGGER_FORMAT,
            TABLE_NAME,
            TABLE_NAME,
            TABLE_NAME,
            KEY_UPDATED_AT,
            CURRENT_TIMESTAMP,
            _ID,
            _ID);

    // Category columns unchanged v1..v4 (onCreate/onUpgrade history).
    /** Array of all the columns. Makes for cleaner code */
    public static final String[] KEY_ARRAY = {
      _ID, KEY_NAME, KEY_COLOR, KEY_VISIBILITY, KEY_CREATED_AT, KEY_UPDATED_AT
    };

    private Category() {
      throw new IllegalAccessError(CANT_INSTANTIATE_CLASS);
    }
  }

  public abstract static class Sms implements BaseColumns {
    public static final String TABLE_NAME = "sms";

    public static final String KEY_DATE = "date";
    public static final String KEY_PERSON = "person";
    public static final String KEY_READ = "read";
    public static final String KEY_SEEN = "seen";
    public static final String KEY_SUBJECT = "subject";
    public static final String KEY_BODY = "body";
    public static final String KEY_ADDRESS = "address";
    public static final String KEY_CATEGORY_ID = "category_id";
    public static final String KEY_PROVIDER_ID = "provider_id";
    public static final String KEY_SIMILAR_TO = "similar_to";
    public static final String KEY_SIM_SCORE = "similarity_score";
    public static final String KEY_CLEANED_SMS = "cleaned_sms";
    public static final String KEY_VISIBILITY = "visibility";
    public static final int SENDER_CONTACT = 0;
    public static final int SENDER_NUMBER = 1;
    public static final int SENDER_COMPANY = 2;
    public static final String KEY_SENDER_TYPE = "sender_type";
    public static final String DEFAULT_SORT_ORDER = KEY_DATE + " DESC";
    public static final String DELETE_TABLE = DROP_TABLE_IF_EXISTS + TABLE_NAME;

    @SuppressWarnings("unused")
    protected static final String[] SENDER_TYPES = new String[] {"contact", "number", "company"};

    protected static final String[] CHANGES_V2 = {
      String.format(ALTER_TABLE_ADD_COLUMN, TABLE_NAME, KEY_CLEANED_SMS, TEXT_TYPE, DEFAULT, "''"),
      String.format(ALTER_TABLE_ADD_COLUMN, TABLE_NAME, KEY_VISIBILITY, INTEGER_TYPE, DEFAULT, "1"),
      String.format(ALTER_TABLE_ADD_COLUMN, TABLE_NAME, KEY_SENDER_TYPE, INTEGER_TYPE, "", ""),
    };
    // Parallel to CHANGES_V2 (same order): column each ALTER adds, so the
    // upgrade can skip ALTERs for columns that already exist.
    protected static final String[] CHANGES_V2_COLUMNS = {
      KEY_CLEANED_SMS, KEY_VISIBILITY, KEY_SENDER_TYPE,
    };
    public static final String KEY_CREATED_AT = COLUMN_CREATED_AT;
    public static final String KEY_UPDATED_AT = COLUMN_UPDATED_AT;
    public static final String UPDATE_AT_TRIGGER =
        String.format(
            CREATE_TRIGGER_FORMAT,
            TABLE_NAME,
            TABLE_NAME,
            TABLE_NAME,
            KEY_UPDATED_AT,
            CURRENT_TIMESTAMP,
            _ID,
            _ID);

    /**
     * Trained/model column group: exact set reset when a model is deleted (SmsDao.deleteModel /
     * deleteModelForCategory). A row is self-trained when similar_to = _id (SmsDao.deleteSmsByMap).
     * Provider dedupe merges this group from a trained duplicate into the surviving row.
     */
    public static final String[] TRAINED_COLUMNS = {KEY_CATEGORY_ID, KEY_SIMILAR_TO, KEY_SIM_SCORE};

    // Per-version column sets derived from DatabaseHelper onCreate/onUpgrade
    // history: v1 CREATE has no cleaned_sms/visibility/sender_type (added by
    // CHANGES_V2 in onUpgrade oldVersion < 2); v3 changed indexes only
    // (DatabaseHelper SMS_INDEXES_V3), so v3 columns equal v2; v4 adds
    // provider_id (KEY_ARRAY below).
    public static final String[] KEY_ARRAY_V1 = {
      _ID,
      KEY_DATE,
      KEY_PERSON,
      KEY_READ,
      KEY_SEEN,
      KEY_SUBJECT,
      KEY_ADDRESS,
      KEY_BODY,
      KEY_CATEGORY_ID,
      KEY_SIMILAR_TO,
      KEY_SIM_SCORE,
      KEY_CREATED_AT,
      KEY_UPDATED_AT
    };
    public static final String[] KEY_ARRAY_V2 = {
      _ID,
      KEY_DATE,
      KEY_PERSON,
      KEY_READ,
      KEY_SEEN,
      KEY_SUBJECT,
      KEY_ADDRESS,
      KEY_BODY,
      KEY_CLEANED_SMS,
      KEY_VISIBILITY,
      KEY_SENDER_TYPE,
      KEY_CATEGORY_ID,
      KEY_SIMILAR_TO,
      KEY_SIM_SCORE,
      KEY_CREATED_AT,
      KEY_UPDATED_AT
    };

    /** Array of all the columns. Makes for cleaner code */
    public static final String[] KEY_ARRAY = {
      _ID,
      KEY_DATE,
      KEY_PERSON,
      KEY_READ,
      KEY_SEEN,
      KEY_ADDRESS,
      KEY_SUBJECT,
      KEY_BODY,
      KEY_CLEANED_SMS,
      KEY_VISIBILITY,
      KEY_SENDER_TYPE,
      KEY_CATEGORY_ID,
      KEY_PROVIDER_ID,
      KEY_SIMILAR_TO,
      KEY_SIM_SCORE,
      KEY_CREATED_AT,
      KEY_UPDATED_AT
    };

    public static final String CREATE_TABLE =
        DatabaseContract.CREATE_TABLE_PREFIX
            + TABLE_NAME
            + " ("
            + _ID
            + INTEGER_TYPE
            + PRIMARY_KEY
            + COMMA_SEP
            + KEY_DATE
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_PERSON
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_READ
            + INTEGER_TYPE
            + DEFAULT
            + " 0"
            + COMMA_SEP
            + KEY_SEEN
            + INTEGER_TYPE
            + DEFAULT
            + " 0"
            + COMMA_SEP
            + KEY_SUBJECT
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_ADDRESS
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_BODY
            + TEXT_TYPE
            + COMMA_SEP
            + KEY_CLEANED_SMS
            + TEXT_TYPE
            + DEFAULT
            + "''"
            + COMMA_SEP
            + KEY_VISIBILITY
            + INTEGER_TYPE
            + DEFAULT
            + " 1"
            + COMMA_SEP
            + KEY_SENDER_TYPE
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_CATEGORY_ID
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_PROVIDER_ID
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_SIMILAR_TO
            + INTEGER_TYPE
            + COMMA_SEP
            + KEY_SIM_SCORE
            + FLOAT_TYPE
            + DEFAULT
            + " 0.0"
            + COMMA_SEP
            + KEY_CREATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + COMMA_SEP
            + KEY_UPDATED_AT
            + TIME_TYPE
            + DEFAULT
            + CURRENT_TIMESTAMP
            + COMMA_SEP
            + " FOREIGN KEY ("
            + KEY_CATEGORY_ID
            + ") REFERENCES "
            + Category.TABLE_NAME
            + "("
            + Category._ID
            + ")"
            + ");";

    private Sms() {
      throw new IllegalAccessError(CANT_INSTANTIATE_CLASS);
    }
  }
}
