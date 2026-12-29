package app.organicmaps.search;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.RecyclerView;
import app.organicmaps.R;
import app.organicmaps.sdk.search.SearchResult;
import app.organicmaps.util.Graphics;
import app.organicmaps.util.ThemeUtils;
import app.organicmaps.util.UiUtils;
import com.google.android.material.textview.MaterialTextView;
import java.util.ArrayList;
import java.util.List;

class SearchAdapter extends RecyclerView.Adapter<SearchAdapter.SearchDataViewHolder>
{
  private static final int SHORT_HORIZON_CLOSE_MIN = 60;
  private static final int SHORT_HORIZON_OPEN_MIN = 15;
  private static final int VIEW_TYPE_FAVORITE = 100;

  static final class FavoriteItem
  {
    final long bookmarkId;
    @NonNull
    final String name;
    @NonNull
    final String categoryName;
    @NonNull
    final String address;
    @Nullable
    final String distance;
    final int matchStart;
    final int matchLength;

    FavoriteItem(long bookmarkId, @NonNull String name, @NonNull String categoryName, @NonNull String address,
                 @Nullable String distance, int matchStart, int matchLength)
    {
      this.bookmarkId = bookmarkId;
      this.name = name;
      this.categoryName = categoryName;
      this.address = address;
      this.distance = distance;
      this.matchStart = matchStart;
      this.matchLength = matchLength;
    }
  }

  private final SearchFragment mSearchFragment;
  @NonNull
  private final List<FavoriteItem> mFavorites = new ArrayList<>();
  @Nullable
  private SearchResult[] mResults;

  static abstract class SearchDataViewHolder extends RecyclerView.ViewHolder
  {
    SearchDataViewHolder(@NonNull View itemView)
    {
      super(itemView);
    }

    abstract void bind(@NonNull SearchResult result, int position);
  }

  private static abstract class BaseResultViewHolder extends SearchDataViewHolder
  {
    SearchResult mResult;
    // Position within search results
    int mOrder;

    BaseResultViewHolder(@NonNull View view)
    {
      super(view);
      if (view instanceof MaterialTextView)
      {
        int tintAttr = getTintAttr();
        if (tintAttr != 0)
          Graphics.tint((MaterialTextView) view, tintAttr);
      }
      view.setOnClickListener(v -> processClick(mResult, mOrder));
    }

    @Override
    void bind(@NonNull SearchResult result, int order)
    {
      mResult = result;
      mOrder = order;
      final MaterialTextView titleView = getTitleView();

      if (titleView != null)
        titleView.setText(mResult.getFormattedTitle(titleView.getContext()));
    }

    @AttrRes
    int getTintAttr()
    {
      return androidx.appcompat.R.attr.colorAccent;
    }

    abstract MaterialTextView getTitleView();

    abstract void processClick(SearchResult result, int order);
  }

  private class SuggestViewHolder extends BaseResultViewHolder
  {
    SuggestViewHolder(@NonNull View view)
    {
      super(view);
    }

    @Override
    MaterialTextView getTitleView()
    {
      return (MaterialTextView) itemView;
    }

    @Override
    void processClick(SearchResult result, int order)
    {
      mSearchFragment.setQuery(result.suggestion, result.type == SearchResult.TYPE_PURE_SUGGEST);
    }
  }

  private class ResultViewHolder extends BaseResultViewHolder
  {
    @NonNull
    final View mFrame;
    @NonNull
    final MaterialTextView mName;
    @NonNull
    final MaterialTextView mOpen;
    @NonNull
    final MaterialTextView mDescription;
    @NonNull
    final MaterialTextView mRegion;
    @NonNull
    final MaterialTextView mDistance;

    @Override
    int getTintAttr()
    {
      return 0;
    }

    ResultViewHolder(@NonNull View view)
    {
      super(view);
      mFrame = view;
      mName = view.findViewById(R.id.title);
      mOpen = view.findViewById(R.id.open);
      mDescription = view.findViewById(R.id.description);
      mRegion = view.findViewById(R.id.region);
      mDistance = view.findViewById(R.id.distance);
    }

    @Override
    MaterialTextView getTitleView()
    {
      return mName;
    }

    @Override
    void bind(@NonNull SearchResult result, int order)
    {
      super.bind(result, order);
      setBackground();

      formatOpeningHours(mResult);
      UiUtils.setTextAndHideIfEmpty(mDescription, mResult.description.description);
      mRegion.setText(mResult.getFormattedAddress(mRegion.getContext()));
      UiUtils.setTextAndHideIfEmpty(mDistance, mResult.description.distance.toString(mFrame.getContext()));
    }

    private void formatOpeningHours(SearchResult result)
    {
      final Resources resources = mSearchFragment.getResources();

      if (result.description.openNow != SearchResult.OPEN_NOW_YES
          && result.description.openNow != SearchResult.OPEN_NOW_NO)
      {
        // Hide if unknown opening hours state
        UiUtils.hide(mOpen);
        return;
      }

      final boolean isOpen = result.description.openNow == SearchResult.OPEN_NOW_YES;
      final int minsToNextState = isOpen ? result.description.minutesUntilClosed : result.description.minutesUntilOpen;

      final boolean shortHorizonClosing = isOpen && minsToNextState >= 0 && minsToNextState <= SHORT_HORIZON_CLOSE_MIN;
      final boolean shortHorizonOpening = !isOpen && minsToNextState >= 0 && minsToNextState <= SHORT_HORIZON_OPEN_MIN;

      if (shortHorizonClosing || shortHorizonOpening)
      {
        final String minsToChangeStr = resources.getQuantityString(
            R.plurals.minutes_short, Math.max(minsToNextState, 1), Math.max(minsToNextState, 1));
        final String nextChangeFormatted =
            resources.getString(isOpen ? R.string.closes_in : R.string.opens_in, minsToChangeStr);

        UiUtils.setTextAndShow(mOpen, nextChangeFormatted);
        mOpen.setTextColor(ContextCompat.getColor(mSearchFragment.getContext(), R.color.base_yellow));
      }
      else
      {
        UiUtils.setTextAndShow(
            mOpen, isOpen ? resources.getString(R.string.editor_time_open) : resources.getString(R.string.closed));
        mOpen.setTextColor(
            ContextCompat.getColor(mSearchFragment.getContext(), isOpen ? R.color.base_green : R.color.base_red));
      }
    }

    private void setBackground()
    {
      final Context context = mSearchFragment.requireActivity();
      final int itemBg = ThemeUtils.getResource(context, R.attr.clickableBackground);
      mFrame.setBackgroundResource(itemBg);
    }

    @Override
    void processClick(SearchResult result, int order)
    {
      mSearchFragment.showSingleResultOnMap(result, order);
    }
  }

  private class FavoriteViewHolder extends SearchDataViewHolder
  {
    @NonNull
    final View mFrame;
    @NonNull
    final MaterialTextView mName;
    @NonNull
    final MaterialTextView mOpen;
    @NonNull
    final MaterialTextView mDescription;
    @NonNull
    final MaterialTextView mRegion;
    @NonNull
    final MaterialTextView mDistance;
    @Nullable
    private FavoriteItem mFavorite;

    FavoriteViewHolder(@NonNull View view)
    {
      super(view);
      mFrame = view;
      mName = view.findViewById(R.id.title);
      mOpen = view.findViewById(R.id.open);
      mDescription = view.findViewById(R.id.description);
      mRegion = view.findViewById(R.id.region);
      mDistance = view.findViewById(R.id.distance);

      final Context context = view.getContext();
      final Drawable star = ContextCompat.getDrawable(context, R.drawable.ic_star);
      if (star != null)
      {
        final Drawable tinted = DrawableCompat.wrap(star.mutate());
        DrawableCompat.setTint(tinted, ContextCompat.getColor(context, R.color.base_yellow));
        final float density = context.getResources().getDisplayMetrics().density;
        final int sizePx = Math.round(16f * density);
        tinted.setBounds(0, 0, sizePx, sizePx);
        mName.setCompoundDrawablesRelative(tinted, null, null, null);
        mName.setCompoundDrawablePadding(Math.round(6f * density));
      }

      view.setOnClickListener(v -> {
        if (mFavorite != null)
          mSearchFragment.showFavoriteOnMap(mFavorite);
      });
    }

    @Override
    void bind(@NonNull SearchResult result, int position)
    {
      // Unused for favorites.
    }

    void bindFavorite(@NonNull FavoriteItem item)
    {
      mFavorite = item;
      final Context context = mFrame.getContext();
      mFrame.setBackgroundResource(ThemeUtils.getResource(context, R.attr.clickableBackground));

      final SpannableStringBuilder title = new SpannableStringBuilder(item.name);
      if (item.matchStart >= 0 && item.matchLength > 0 && item.matchStart + item.matchLength <= title.length())
      {
        title.setSpan(new StyleSpan(Typeface.BOLD), item.matchStart, item.matchStart + item.matchLength,
                      Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
      mName.setText(title);
      UiUtils.hide(mOpen);

      final String label = TextUtils.isEmpty(item.categoryName)
                               ? context.getString(R.string.search_favorite_label)
                               : context.getString(R.string.search_favorite_label_with_category, item.categoryName);
      UiUtils.setTextAndShow(mDescription, label);
      UiUtils.setTextAndHideIfEmpty(mRegion, item.address);
      UiUtils.setTextAndHideIfEmpty(mDistance, item.distance);
    }
  }

  SearchAdapter(SearchFragment fragment)
  {
    mSearchFragment = fragment;
  }

  @NonNull
  @Override
  public SearchDataViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType)
  {
    final LayoutInflater inflater = LayoutInflater.from(parent.getContext());

    return switch (viewType)
    {
      case VIEW_TYPE_FAVORITE ->
        new FavoriteViewHolder(inflater.inflate(R.layout.item_search_result, parent, false));
      case SearchResult.TYPE_SUGGEST, SearchResult.TYPE_PURE_SUGGEST ->
        new SuggestViewHolder(inflater.inflate(R.layout.item_search_suggest, parent, false));
      case SearchResult.TYPE_RESULT ->
        new ResultViewHolder(inflater.inflate(R.layout.item_search_result, parent, false));
      default -> throw new IllegalArgumentException("Unhandled view type given");
    };
  }

  @Override
  public void onBindViewHolder(@NonNull SearchDataViewHolder holder, int position)
  {
    final int favCount = mFavorites.size();
    if (position < favCount)
    {
      ((FavoriteViewHolder) holder).bindFavorite(mFavorites.get(position));
      return;
    }

    final int resultIndex = position - favCount;
    holder.bind(mResults[resultIndex], resultIndex);
  }

  @Override
  public int getItemViewType(int position)
  {
    final int favCount = mFavorites.size();
    if (position < favCount)
      return VIEW_TYPE_FAVORITE;

    return mResults[position - favCount].type;
  }

  @Override
  public long getItemId(int position)
  {
    return position;
  }

  @Override
  public int getItemCount()
  {
    int res = mFavorites.size();
    if (mResults != null)
      res += mResults.length;
    return res;
  }

  public void clear()
  {
    mFavorites.clear();
    mResults = null;
    notifyDataSetChanged();
  }

  void refreshFavorites(@NonNull List<FavoriteItem> favorites)
  {
    mFavorites.clear();
    mFavorites.addAll(favorites);
    notifyDataSetChanged();
  }

  void refreshData(@Nullable SearchResult[] results)
  {
    mResults = results;
    notifyDataSetChanged();
  }
}
