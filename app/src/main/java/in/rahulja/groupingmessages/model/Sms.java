package in.rahulja.groupingmessages.model;

public final class Sms {

  private final long id;
  private final long categoryId;
  private final long date;
  private final int visibility;
  private final int read;
  private final String address;
  private final String body;
  private final long similarTo;
  private final float simScore;

  public Sms(
      long id,
      long categoryId,
      long date,
      int visibility,
      int read,
      String address,
      String body,
      long similarTo) {
    this(id, categoryId, date, visibility, read, address, body, similarTo, 0.0f);
  }

  public Sms(
      long id,
      long categoryId,
      long date,
      int visibility,
      int read,
      String address,
      String body,
      long similarTo,
      float simScore) {
    this.id = id;
    this.categoryId = categoryId;
    this.date = date;
    this.visibility = visibility;
    this.read = read;
    this.address = address;
    this.body = body;
    this.similarTo = similarTo;
    this.simScore = simScore;
  }

  public long getId() {
    return id;
  }

  public long getCategoryId() {
    return categoryId;
  }

  public long getDate() {
    return date;
  }

  public int getVisibility() {
    return visibility;
  }

  public int getRead() {
    return read;
  }

  public String getAddress() {
    return address;
  }

  public String getBody() {
    return body;
  }

  public long getSimilarTo() {
    return similarTo;
  }

  public float getSimScore() {
    return simScore;
  }
}
