/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 *
 * Modified for wispy-morphe-tweaks: made independent of the Piko extension.
 */

package app.wispy.extension.instagram.feedwhitelist;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Followed accounts whose home feed posts and stories are kept (whitelist) or hidden (blacklist).
 * Feed and stories are selected separately, and one with nothing selected is not filtered.
 */
@SuppressWarnings("unused")
public final class FeedWhitelist {

    static final String TAG = "WispyFeedWhitelist";

    private static final String PREFERENCES = "wispy_feed_whitelist";
    private static final String KEY_ACCOUNTS = "accounts";
    private static final String KEY_BLACKLIST = "blacklist";

    static final class Account {
        final String id;
        final String username;
        final String fullName;
        /** Signed CDN links expire, so the picture is only kept for the current list. */
        final String pictureUrl;
        final boolean feed;
        final boolean story;

        Account(String id, String username, String fullName, String pictureUrl, boolean feed, boolean story) {
            this.id = id;
            this.username = username == null ? "" : username;
            this.fullName = fullName == null || fullName.equals(username) ? "" : fullName;
            this.pictureUrl = pictureUrl;
            this.feed = feed;
            this.story = story;
        }

        Account withTargets(boolean feed, boolean story) {
            return new Account(id, username, fullName, pictureUrl, feed, story);
        }
    }

    private static volatile Context context;
    private static boolean loaded;
    private static Map<String, Account> selected = Collections.emptyMap();
    private static Set<String> feedIds = Collections.emptySet();
    private static Set<String> storyIds = Collections.emptySet();
    private static boolean blacklist;
    private static final Set<Object> homeLoadMoreBinders =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** Posts to have in the feed, and to add when its end is reached, without having to scroll. */
    private static final int AUTO_LOAD_POSTS = 5;
    /** Pages loaded for that before auto-loading pauses. */
    private static final int MAX_AUTO_LOADS = 20;
    /** How long after the last auto-loaded page a paused feed may auto-load again. */
    private static final long AUTO_LOAD_PAUSE_MS = 30_000L;
    /** How often a running page request is checked, and how many checks to wait for it. */
    private static final long AUTO_LOAD_CHECK_MS = 500L;
    private static final int MAX_AUTO_LOAD_WAITS = 60;
    private static final AtomicInteger autoLoads = new AtomicInteger();
    // Instagram replaces both when it recreates the home feed.
    private static volatile WeakReference<Object> homeStore = new WeakReference<>(null);
    private static volatile WeakReference<Object> homeLoadMore = new WeakReference<>(null);
    /** Whether the filter removed every reel of the last story tray response. */
    private static volatile boolean storyTrayEmptied;
    // Main thread only.
    private static long lastAutoLoadMs;
    private static boolean autoLoading;

    private FeedWhitelist() {
    }

    static void setContext(Context appContext) {
        if (context == null && appContext != null) context = appContext;
    }

    private static SharedPreferences preferences() {
        Context current = context;
        if (current == null) {
            try {
                // The feed can be filled before the first activity is created.
                current = (Context) Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null);
                context = current;
            } catch (Throwable ignored) {
            }
        }
        return current == null ? null : current.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    /** Reads the stored selection once. Until there is a context nothing is filtered. */
    private static void load() {
        if (loaded) return;
        SharedPreferences preferences = preferences();
        if (preferences == null) return;
        apply(parse(preferences.getString(KEY_ACCOUNTS, "")));
        blacklist = preferences.getBoolean(KEY_BLACKLIST, false);
        loaded = true;
    }

    private static void apply(Map<String, Account> accounts) {
        Set<String> feed = new HashSet<>();
        Set<String> story = new HashSet<>();
        for (Account account : accounts.values()) {
            if (account.feed) feed.add(account.id);
            if (account.story) story.add(account.id);
        }
        selected = Collections.unmodifiableMap(accounts);
        feedIds = feed;
        storyIds = story;
        autoLoads.set(0);
    }

    /** Accounts selected for the feed or stories by id, in the order they were picked. */
    static synchronized Map<String, Account> selected() {
        load();
        return selected;
    }

    static Account get(String id) {
        return selected().get(id);
    }

    /** Saves which of the feed and stories the account is selected for. */
    static synchronized void set(Account account, boolean feed, boolean story) {
        Map<String, Account> accounts = new LinkedHashMap<>(selected());
        if (feed || story) {
            accounts.put(account.id, account.withTargets(feed, story));
        } else {
            accounts.remove(account.id);
        }
        save(accounts);
    }

    static synchronized void clear() {
        save(new LinkedHashMap<>());
    }

    static synchronized boolean isBlacklist() {
        load();
        return blacklist;
    }

    static synchronized void setBlacklist(boolean value) {
        load();
        blacklist = value;
        autoLoads.set(0);
        SharedPreferences preferences = preferences();
        if (preferences != null) preferences.edit().putBoolean(KEY_BLACKLIST, value).apply();
    }

    /** Injection point: an item about to be added to the home feed, from the network or the on-device feed cache. */
    public static boolean isAllowedInFeed(Object item) {
        try {
            Set<String> ids;
            boolean hide;
            synchronized (FeedWhitelist.class) {
                load();
                ids = feedIds;
                hide = blacklist;
            }
            if (ids.isEmpty()) return true;
            // Feed units without a post, such as the end of feed marker, are not filtered.
            String ownerId = postOwnerId(item);
            return ownerId == null || ids.contains(ownerId) != hide;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to read the owner of a feed item", e);
            return true;
        }
    }

    /** ID of the account that posted a feed item, or null if it is not a post. */
    private static String postOwnerId(Object item) {
        return Instagram.userId(Instagram.mediaUser(Instagram.feedItemMedia(item)));
    }

    /** Posts in the home feed, without units such as the end of feed marker. */
    private static int countPosts() {
        List<?> items = Instagram.feedItems(homeStore.get());
        if (items == null) return 0;
        int posts = 0;
        for (Object item : items.toArray()) {
            if (postOwnerId(item) != null) posts++;
        }
        return posts;
    }

    /** Injection point: records the LoadMore binder instance used by the Home feed. */
    public static void markHomeLoadMoreBinder(Object binder) {
        if (binder != null) homeLoadMoreBinders.add(binder);
    }

    /**
     * Injection point: called from MainfeedAdapter.buildModels, so after every change to the feed.
     * Instagram only loads further pages while scrolling, which a mostly filtered feed is too short for.
     */
    public static void onHomeFeedBuilt(Object store, Object loadMore) {
        if (homeStore.get() != store) homeStore = new WeakReference<>(store);
        if (homeLoadMore.get() != loadMore) homeLoadMore = new WeakReference<>(loadMore);
        startAutoLoad(false);
    }

    /** Injection point: called when the Home feed's LoadMore row is bound. */
    public static void onLoadMoreBind(Object binder, Object loadMore) {
        if (binder != null && homeLoadMoreBinders.contains(binder)) startAutoLoad(true);
    }

    private static synchronized boolean isFeedFiltered() {
        load();
        return !feedIds.isEmpty();
    }

    /** Loads pages until the feed has enough posts, or enough more posts if its end was reached. */
    private static void startAutoLoad(boolean endReached) {
        try {
            if (!isFeedFiltered()) return;
            mainHandler.post(() -> {
                if (autoLoading) return;
                try {
                    int posts = countPosts();
                    int wantedPosts = endReached ? posts + AUTO_LOAD_POSTS : AUTO_LOAD_POSTS;
                    if (posts >= wantedPosts) return;
                    if (System.currentTimeMillis() - lastAutoLoadMs >= AUTO_LOAD_PAUSE_MS) autoLoads.set(0);
                    autoLoading = true;
                    continueAutoLoad(wantedPosts, 0);
                } catch (Throwable e) {
                    Log.e(TAG, "Failed to count the posts in the feed", e);
                }
            });
        } catch (Throwable e) {
            Log.e(TAG, "Failed to auto-load the next feed page", e);
        }
    }

    /** Requests pages one at a time, checking on each request until it has finished. */
    private static void continueAutoLoad(int wantedPosts, int waits) {
        try {
            Object loadMore = homeLoadMore.get();
            if (loadMore != null && isFeedFiltered() && waits < MAX_AUTO_LOAD_WAITS) {
                if (Instagram.isLoadingPage(loadMore)) {
                    mainHandler.postDelayed(
                            () -> continueAutoLoad(wantedPosts, waits + 1), AUTO_LOAD_CHECK_MS);
                    return;
                }
                int posts = countPosts();
                boolean morePages = Instagram.hasMorePages(loadMore);
                if (posts < wantedPosts && morePages && autoLoads.get() < MAX_AUTO_LOADS) {
                    Log.i(TAG, "Loading feed page " + autoLoads.incrementAndGet() + " of up to "
                            + MAX_AUTO_LOADS + ", " + posts + " of " + wantedPosts + " posts");
                    lastAutoLoadMs = System.currentTimeMillis();
                    Instagram.triggerLoadMore(loadMore);
                    mainHandler.postDelayed(
                            () -> continueAutoLoad(wantedPosts, 0), AUTO_LOAD_CHECK_MS);
                    return;
                }
                Log.i(TAG, "Stopped loading at " + posts + " of " + wantedPosts + " posts after "
                        + autoLoads.get() + " pages, more pages: " + morePages);
                if (posts >= wantedPosts) autoLoads.set(0);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Failed to auto-load the next feed page", e);
        }
        autoLoading = false;
    }

    /**
     * Injection point: the reels about to be added to the home story tray.
     */
    public static List<Object> filterStoryTray(Object viewer, List<Object> reels) {
        storyTrayEmptied = false;
        try {
            if (reels == null || reels.isEmpty()) return reels;
            Set<String> ids;
            boolean hide;
            synchronized (FeedWhitelist.class) {
                load();
                ids = storyIds;
                hide = blacklist;
            }
            if (ids.isEmpty()) return reels;

            String viewerId = Instagram.userId(viewer);
            List<Object> filtered = new ArrayList<>(reels.size());
            for (Object reel : reels) {
                String ownerId = Instagram.userId(Instagram.reelUser(reel));
                // Your own story and reels without a single owner, such as live rooms, stay.
                if (ownerId == null || ownerId.equals(viewerId) || ids.contains(ownerId) != hide) {
                    filtered.add(reel);
                }
            }
            storyTrayEmptied = filtered.isEmpty();
            return filtered;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to filter the story tray", e);
            return reels;
        }
    }

    /**
     * Injection point: called after the home story tray was filled, with the tray it replaced.
     * Instagram puts that one back if the new tray is empty, so it is dropped if the filter did that.
     */
    public static void onStoryTrayFilled(Collection<?> oldTray) {
        if (storyTrayEmptied) oldTray.clear();
    }

    /**
     * Injection point: remaining reel IDs queued for story tray tail-loading.
     */
    public static List<String> filterRemainingReelIds(List<String> reelIds) {
        try {
            if (reelIds == null || reelIds.isEmpty()) return reelIds;
            Set<String> ids;
            boolean hide;
            synchronized (FeedWhitelist.class) {
                load();
                ids = storyIds;
                hide = blacklist;
            }
            if (ids.isEmpty()) return reelIds;

            List<String> filtered = new ArrayList<>();
            for (String id : reelIds) {
                if (id != null && ids.contains(id) != hide) {
                    filtered.add(id);
                }
            }
            return filtered;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to filter remaining story tray ids", e);
            return reelIds;
        }
    }

    private static Map<String, Account> parse(String value) {
        Map<String, Account> accounts = new LinkedHashMap<>();
        if (value == null || value.isEmpty()) return accounts;
        try {
            JSONArray array = new JSONArray(value);
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.getJSONObject(i);
                String id = entry.optString("id");
                if (id.isEmpty()) continue;
                accounts.put(id, new Account(id, entry.optString("username"), entry.optString("full_name"),
                        null, entry.optBoolean("feed", true), entry.optBoolean("story", false)));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to read the feed whitelist", e);
        }
        return accounts;
    }

    private static void save(Map<String, Account> accounts) {
        String value = "";
        try {
            if (!accounts.isEmpty()) {
                JSONArray array = new JSONArray();
                for (Account account : accounts.values()) {
                    array.put(new JSONObject()
                            .put("id", account.id)
                            .put("username", account.username)
                            .put("full_name", account.fullName)
                            .put("feed", account.feed)
                            .put("story", account.story));
                }
                value = array.toString();
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to save the feed whitelist", e);
            return;
        }
        apply(accounts);
        SharedPreferences preferences = preferences();
        if (preferences != null) preferences.edit().putString(KEY_ACCOUNTS, value).apply();
    }
}
