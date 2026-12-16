package in.rahulja.groupingmessages.domain;

/** Best category suggestion for an unclassified message. */
public final class Suggestion {
  public final long categoryId;
  public final double score;

  public Suggestion(long categoryId, double score) {
    this.categoryId = categoryId;
    this.score = score;
  }
}
