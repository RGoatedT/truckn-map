package app.organicmaps.sdk;

import androidx.annotation.Keep;
import androidx.annotation.MainThread;

@Keep
public interface ViewportListener
{
  @MainThread
  void onViewportChanged();
}
