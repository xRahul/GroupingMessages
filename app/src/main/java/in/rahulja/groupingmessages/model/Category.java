package in.rahulja.groupingmessages.model;

public final class Category {

  private final long id;
  private final String name;
  private final int color;

  public Category(long id, String name, int color) {
    this.id = id;
    this.name = name;
    this.color = color;
  }

  public long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public int getColor() {
    return color;
  }
}
