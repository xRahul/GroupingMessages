package in.rahulja.groupingmessages.data.repository;

import android.content.Context;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import java.util.List;
import java.util.Map;

public class CategoryRepositoryImpl implements CategoryRepository {

  @Override
  public List<Map<String, String>> getAllVisibleCategories(Context context) {
    return CategoryDao.getAllVisibleCategories(context);
  }

  @Override
  public Boolean addCategory(Context context, Map<String, String> category) {
    return CategoryDao.addCategory(context, category);
  }

  @Override
  public void deleteCategory(Context context, long categoryId) {
    CategoryDao.deleteCategory(context, categoryId);
  }

  @Override
  public Map<Long, String> getVisibleCategoryNameMap(Context context) {
    return CategoryDao.getVisibleCategoryNameMap(context);
  }
}
