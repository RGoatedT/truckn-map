package app.organicmaps.maplayer.satellite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.maplayer.satellite.SatelliteManager;

@Keep
public class UsgsSatelliteOverlayView extends View
{
  private static final int TILE_SIZE = 256;
  private static final int MIN_ZOOM = 1;
  private static final int MAX_TILES_PER_FRAME = 144;
  private static final int MAX_PARENT_FALLBACK_LEVELS = 5;
  private static final int MIN_OPACITY_FOR_HYBRID_LABELS = 60;
  private static final int MAX_PERSPECTIVE_RETRIES = 12;
  private static final long PERSPECTIVE_RETRY_DELAY_MS = 80L;
  private static final double LN2 = Math.log(2.0);

  private final Paint mBasePaint = new Paint();
  private final Paint mOverlayPaint = new Paint();
  private final Matrix mMatrix = new Matrix();
  private final Path mClipPath = new Path();
  private final float[] mSrcPts = new float[6];
  private final float[] mDstPts = new float[6];
  private final Runnable mInvalidateRunnable = this::invalidate;
  private final Runnable mPerspectiveRetryRunnable = this::invalidate;
  private int mOpacityPercent = SatelliteManager.DEFAULT_OPACITY_PERCENT;
  private int mPerspectiveRetries = 0;
  @Nullable
  private UsgsTileProvider mTileProvider;

  public UsgsSatelliteOverlayView(@NonNull Context context)
  {
    super(context);
    init(context);
  }

  public UsgsSatelliteOverlayView(@NonNull Context context, @Nullable AttributeSet attrs)
  {
    super(context, attrs);
    init(context);
  }

  public UsgsSatelliteOverlayView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr)
  {
    super(context, attrs, defStyleAttr);
    init(context);
  }

  private void init(@NonNull Context context)
  {
    mBasePaint.setFilterBitmap(true);
    mBasePaint.setAntiAlias(false);
    mBasePaint.setDither(true);
    mOverlayPaint.setFilterBitmap(true);
    mOverlayPaint.setAntiAlias(false);
    mOverlayPaint.setAlpha(255);
    setOpacityPercent(SatelliteManager.getOpacityPercent(context));
    setClickable(false);
    setFocusable(false);
    if (!isInEditMode())
      mTileProvider = UsgsTileProvider.getInstance(context);
  }

  public void setOpacityPercent(int opacityPercent)
  {
    mOpacityPercent = Math.max(SatelliteManager.MIN_OPACITY_PERCENT,
                               Math.min(SatelliteManager.MAX_OPACITY_PERCENT, opacityPercent));
    mBasePaint.setAlpha(Math.round(mOpacityPercent * 255f / 100f));
    invalidate();
  }

  @Override
  protected void onDetachedFromWindow()
  {
    removeCallbacks(mPerspectiveRetryRunnable);
    super.onDetachedFromWindow();
  }

  @Override
  protected void onDraw(@NonNull Canvas canvas)
  {
    super.onDraw(canvas);
    final Context context = getContext();
    if (isInEditMode() || mTileProvider == null || !SatelliteManager.isEnabled(context))
      return;

    final double[] proj = Framework.nativeGetViewportProjection();
    if (proj == null || proj.length < 11)
      return;

    // Wait briefly if Drape is mid-transition out of 3D perspective tilt.
    if (proj[10] > 0.5)
    {
      if (mPerspectiveRetries < MAX_PERSPECTIVE_RETRIES)
      {
        mPerspectiveRetries++;
        removeCallbacks(mPerspectiveRetryRunnable);
        postDelayed(mPerspectiveRetryRunnable, PERSPECTIVE_RETRY_DELAY_MS);
      }
      return;
    }
    mPerspectiveRetries = 0;

    final double p0x = proj[0];
    final double p0y = proj[1];
    final double ax = proj[2];
    final double ay = proj[3];
    final double bx = proj[4];
    final double by = proj[5];
    final double minGx = proj[6];
    final double minGy = proj[7];
    final double maxGx = proj[8];
    final double maxGy = proj[9];

    final double pxPerDeg = Math.hypot(ax, ay);
    if (pxPerDeg <= 1e-6)
      return;

    final String provider = SatelliteManager.getProvider(context);
    final String baseLayer = UsgsTileProvider.baseLayerForProvider(provider);
    final int baseMaxZ = UsgsTileProvider.maxNativeZoomForLayer(baseLayer);

    // Pass 1: Base satellite imagery (drawn at user opacity; 100% opaque by default).
    drawTiledLayer(canvas, baseLayer, baseMaxZ, mBasePaint, true,
                   p0x, p0y, ax, ay, bx, by, minGx, minGy, maxGx, maxGy, pxPerDeg);

    // Pass 2 & 3: Transparent roads and place labels stacked above satellite (Google Hybrid style).
    if (SatelliteManager.isLabelsEnabled(context) && mOpacityPercent >= MIN_OPACITY_FOR_HYBRID_LABELS)
    {
      drawTiledLayer(canvas, UsgsTileProvider.LAYER_ESRI_ROADS, UsgsTileProvider.MAX_ZOOM_ESRI_REF,
                     mOverlayPaint, false,
                     p0x, p0y, ax, ay, bx, by, minGx, minGy, maxGx, maxGy, pxPerDeg);
      drawTiledLayer(canvas, UsgsTileProvider.LAYER_ESRI_LABELS, UsgsTileProvider.MAX_ZOOM_ESRI_REF,
                     mOverlayPaint, false,
                     p0x, p0y, ax, ay, bx, by, minGx, minGy, maxGx, maxGy, pxPerDeg);
    }
  }

  private void drawTiledLayer(@NonNull Canvas canvas, @NonNull String layerId, int maxNativeZoom,
                              @NonNull Paint paint, boolean useParentFallback,
                              double p0x, double p0y, double ax, double ay, double bx, double by,
                              double minGx, double minGy, double maxGx, double maxGy, double pxPerDeg)
  {
    if (mTileProvider == null)
      return;

    final int desiredZ = (int) Math.floor(Math.log((360.0 * pxPerDeg) / TILE_SIZE) / LN2);
    int tileZ = Math.max(MIN_ZOOM, Math.min(maxNativeZoom, desiredZ));

    int n = 1 << tileZ;
    int xMin = clampInt((int) Math.floor(((minGx + 180.0) / 360.0) * n), 0, n - 1);
    int xMax = clampInt((int) Math.floor(((maxGx + 180.0) / 360.0) * n), 0, n - 1);
    int yMin = clampInt((int) Math.floor(((180.0 - maxGy) / 360.0) * n), 0, n - 1);
    int yMax = clampInt((int) Math.floor(((180.0 - minGy) / 360.0) * n), 0, n - 1);

    while (tileZ > MIN_ZOOM && ((long) (xMax - xMin + 1) * (yMax - yMin + 1)) > MAX_TILES_PER_FRAME)
    {
      tileZ--;
      n = 1 << tileZ;
      xMin = clampInt((int) Math.floor(((minGx + 180.0) / 360.0) * n), 0, n - 1);
      xMax = clampInt((int) Math.floor(((maxGx + 180.0) / 360.0) * n), 0, n - 1);
      yMin = clampInt((int) Math.floor(((180.0 - maxGy) / 360.0) * n), 0, n - 1);
      yMax = clampInt((int) Math.floor(((180.0 - minGy) / 360.0) * n), 0, n - 1);
    }

    for (int tx = xMin; tx <= xMax; tx++)
    {
      final double gx0 = -180.0 + ((double) tx / n) * 360.0;
      final double gx1 = -180.0 + ((double) (tx + 1) / n) * 360.0;
      for (int ty = yMin; ty <= yMax; ty++)
      {
        final double gyTop = 180.0 - ((double) ty / n) * 360.0;
        final double gyBottom = 180.0 - ((double) (ty + 1) / n) * 360.0;

        final float tlx = (float) (p0x + gx0 * ax + gyTop * bx);
        final float tly = (float) (p0y + gx0 * ay + gyTop * by);
        final float trx = (float) (p0x + gx1 * ax + gyTop * bx);
        final float tryY = (float) (p0y + gx1 * ay + gyTop * by);
        final float blx = (float) (p0x + gx0 * ax + gyBottom * bx);
        final float bly = (float) (p0y + gx0 * ay + gyBottom * by);

        mDstPts[0] = tlx;
        mDstPts[1] = tly;
        mDstPts[2] = trx;
        mDstPts[3] = tryY;
        mDstPts[4] = blx;
        mDstPts[5] = bly;

        final Bitmap bmp = mTileProvider.getCachedOrFetch(layerId, tileZ, tx, ty, mInvalidateRunnable);
        if (bmp != null && !bmp.isRecycled())
        {
          mSrcPts[0] = 0f;
          mSrcPts[1] = 0f;
          mSrcPts[2] = bmp.getWidth();
          mSrcPts[3] = 0f;
          mSrcPts[4] = 0f;
          mSrcPts[5] = bmp.getHeight();
          mMatrix.setPolyToPoly(mSrcPts, 0, mDstPts, 0, 3);
          canvas.drawBitmap(bmp, mMatrix, paint);
        }
        else if (useParentFallback)
        {
          final float brx = (float) (p0x + gx1 * ax + gyBottom * bx);
          final float bry = (float) (p0y + gx1 * ay + gyBottom * by);
          drawParentFallback(canvas, layerId, paint, tileZ, tx, ty, tlx, tly, trx, tryY, brx, bry, blx, bly);
        }
      }
    }
  }

  private void drawParentFallback(@NonNull Canvas canvas, @NonNull String layerId, @NonNull Paint paint,
                                  int tileZ, int tx, int ty,
                                  float tlx, float tly, float trx, float tryY,
                                  float brx, float bry, float blx, float bly)
  {
    if (mTileProvider == null)
      return;

    final int minParentZ = Math.max(MIN_ZOOM, tileZ - MAX_PARENT_FALLBACK_LEVELS);
    for (int pz = tileZ - 1; pz >= minParentZ; pz--)
    {
      final int shift = tileZ - pz;
      final int px = tx >> shift;
      final int py = ty >> shift;
      final Bitmap parentBmp = mTileProvider.getFromMemoryCacheOnly(layerId, pz, px, py);
      if (parentBmp == null || parentBmp.isRecycled())
        continue;

      final int scale = 1 << shift;
      final float subW = parentBmp.getWidth() / (float) scale;
      final float subH = parentBmp.getHeight() / (float) scale;
      final float subX = (tx - (px << shift)) * subW;
      final float subY = (ty - (py << shift)) * subH;

      mSrcPts[0] = subX;
      mSrcPts[1] = subY;
      mSrcPts[2] = subX + subW;
      mSrcPts[3] = subY;
      mSrcPts[4] = subX;
      mSrcPts[5] = subY + subH;

      mMatrix.setPolyToPoly(mSrcPts, 0, mDstPts, 0, 3);

      // Clip to the destination quad so the rest of the parent bitmap does not bleed into neighbors.
      mClipPath.reset();
      mClipPath.moveTo(tlx, tly);
      mClipPath.lineTo(trx, tryY);
      mClipPath.lineTo(brx, bry);
      mClipPath.lineTo(blx, bly);
      mClipPath.close();

      canvas.save();
      canvas.clipPath(mClipPath);
      canvas.drawBitmap(parentBmp, mMatrix, paint);
      canvas.restore();
      return;
    }
  }

  private static int clampInt(int value, int min, int max)
  {
    return Math.max(min, Math.min(max, value));
  }
}
