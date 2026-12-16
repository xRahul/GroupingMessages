package in.rahulja.groupingmessages.data.backup;

import android.content.Context;
import in.rahulja.groupingmessages.db.DatabaseBackup;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class BackupRepository {

  public BackupRepository() {}

  public void exportTo(Context context, OutputStream out) throws IOException {
    DatabaseBackup.exportTo(context, out);
  }

  public void exportEncryptedTo(Context context, OutputStream out, char[] passphrase)
      throws IOException {
    DatabaseBackup.exportEncryptedTo(context, out, passphrase);
  }

  public void importFrom(Context context, InputStream in, char[] passphrase) throws IOException {
    DatabaseBackup.importFrom(context, in, passphrase);
  }
}
