package in.rahulja.groupingmessages.data.repository;

import android.content.Context;
import java.util.List;
import java.util.Map;

public interface CategoryRepository {

  List<Map<String, String>> getAllVisibleCategories(Context context);

  Boolean addCategory(Context context, Map<String, String> category);

  void deleteCategory(Context context, long categoryId);

  Map<Long, String> getVisibleCategoryNameMap(Context context);
}
