# Wispy Tweaks

Wispy's patches for use with Morphe.

## ❓ About

Standalone patches that can be applied on their own or alongside other patch bundles.

- **Instagram: Whitelist followed accounts.** Use the button on your profile page to pick followed accounts
  whose home feed posts and stories are the only ones shown (whitelist) or are hidden (blacklist).
  Derived from [Piko](https://github.com/crimera/piko), see [NOTICE](NOTICE).

### Using the whitelist

1. Open your Instagram profile and tap **Feed whitelist**.
2. Choose **Whitelist** or **Blacklist**.
3. Tap **Feed** or **Story** next to an account to filter its posts or its stories.
   If someone you just followed is missing, tap **Refresh list**.
4. Refresh the home page.

Good to know:

- Feed and stories are filtered separately. If no account is selected for one of them, it isn't filtered.
- In whitelist mode, suggested posts and your own posts are hidden from the home feed too. Your own story stays.
- When most posts are filtered out, more pages are loaded until the feed has 5 posts, up to 20 pages at a time.
  Posts can take a few seconds to appear.
- The selection is shared by all Instagram accounts on the device.

### How to use these patches

Click the button below, or manually add this repo url to Morphe Manager: https://github.com/VVispy/wispy-morphe-tweaks

<a href="https://morphe.software/add-source?github=VVispy/wispy-morphe-tweaks">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## 🩹 Patches list

<!-- PATCHES_START EXPANDED -->
> **[v1.1.0](https://github.com/VVispy/wispy-morphe-tweaks/releases/tag/v1.1.0)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`main`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**1 patches** across **1 apps**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**Instagram**](PATCHES.md#instagram-cominstagramandroid) | 1 | `458.0.0.58.163` | [`com.instagram.android`](https://play.google.com/store/apps/details?id=com.instagram.android) |
<!-- PATCHES_END -->

### 🛠️ Building locally

- Run `./gradlew buildAndroid`
- The built patches .mpp file is found in `patches/build/libs/patches-*.mpp`
- Patch the mpp file using [Morphe-Desktop](https://github.com/MorpheApp/morphe-desktop)
  like any other patch bundle.

See the [Morphe documentation](https://github.com/MorpheApp/morphe-documentation) for more information.

## 📜 License

Wispy Tweaks are licensed under the [GNU General Public License v3.0](LICENSE)
