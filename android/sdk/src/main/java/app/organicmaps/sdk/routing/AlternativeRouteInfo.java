package app.organicmaps.sdk.routing;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;

@Keep
public final class AlternativeRouteInfo
{
  public final int index;
  public final double distanceMeters;
  public final int timeSeconds;
  public final boolean isSelected;
  @NonNull
  public final double[] latLons;

  public AlternativeRouteInfo(int index, double distanceMeters, int timeSeconds, boolean isSelected,
                              @NonNull double[] latLons)
  {
    this.index = index;
    this.distanceMeters = distanceMeters;
    this.timeSeconds = timeSeconds;
    this.isSelected = isSelected;
    this.latLons = latLons;
  }
}
