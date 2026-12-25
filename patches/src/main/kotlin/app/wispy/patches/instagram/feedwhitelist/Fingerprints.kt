/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 *
 * Modified for wispy-morphe-tweaks: made independent of the other Piko patches.
 */

package app.wispy.patches.instagram.feedwhitelist

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.instanceOf
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val IG_FRAGMENT_ACTIVITY_CLASS = "Lcom/instagram/base/activity/IgFragmentActivity;"
internal const val USER_SESSION_CLASS = "Lcom/instagram/common/session/UserSession;"
internal const val REEL_RESPONSE_ITEM_CLASS = "Lcom/instagram/model/reels/ReelResponseItem;"
private const val LIVE_TREE_CLASS = "Lcom/instagram/pando/livetree/LiveTreeJNI;"

/**
 * Obfuscated model class, found by its server type name. The plain data class behind each model
 * has the same type name, but only the model itself holds a live tree.
 */
internal open class ModelTypeNameFingerprint(typeName: String) : Fingerprint(
    name = "getTypeName",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf(typeName),
    custom = { _, classDef -> classDef.fields.any { it.type == LIVE_TREE_CLASS } },
)

internal object UserTypeNameFingerprint : ModelTypeNameFingerprint("XDTUserDict")

internal object MediaTypeNameFingerprint : ModelTypeNameFingerprint("XDTMediaDict")

internal val USER_CLASS: String get() = UserTypeNameFingerprint.originalClassDef.type
internal val MEDIA_CLASS: String get() = MediaTypeNameFingerprint.originalClassDef.type

/**
 * Reads a model's value by the hash code of its server field name.
 */
internal fun modelValueFingerprint(modelClass: String) = Fingerprint(
    definingClass = modelClass,
    isStatic = false,
    returnType = "Ljava/lang/Object;",
    parameters = listOf("I"),
    filters = listOf(
        opcode(Opcode.SHR_INT_LIT8),
        opcode(Opcode.AND_INT_LIT8, location = MatchAfterImmediately()),
        opcode(Opcode.PACKED_SWITCH, location = MatchAfterImmediately()),
    ),
)

/**
 * Home feed response parser, which names the home feed item type.
 */
internal object MainFeedResponseParseFingerprint : Fingerprint(
    name = "unsafeParseFromJson",
    returnType = "Ljava/lang/Object;",
    strings = listOf("pagination_source", "is_initial_split_head_load_request", "more_available", "next_max_id"),
    filters = listOf(
        string("feed_items"),
        // Parses one feed item.
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L")),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/util/List;"),
    ),
)

/**
 * Adds an item to a list store. The home feed store, and so its cached and fetched posts, goes
 * through here.
 */
internal object ListStoreInsertFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/lang/Object;", "I", "Z"),
    filters = listOf(
        // Item key.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Ljava/lang/Object;"), returnType = "Ljava/lang/String;"),
        methodCall(smali = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;"),
        methodCall(smali = "Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
        methodCall(smali = "Ljava/util/AbstractList;->add(ILjava/lang/Object;)V"),
    ),
    custom = { method, _ -> method.parameterTypes.first() == method.definingClass },
)

/**
 * Home feed adapter models, which read the home feed store.
 */
internal object MainFeedStoreFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("MainfeedAdapter.buildModels"),
        string("updateHelper"),
        opcode(Opcode.CHECK_CAST),
    ),
)

/**
 * Adds decoded reels to the home story tray.
 */
internal object PopulateStoryTrayFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    parameters = listOf(
        "L", "L", "L", "L", "Ljava/lang/String;",
        "Ljava/util/List;", "Ljava/util/List;", "Z", "Z",
    ),
    filters = listOf(string("ReelStore.maybeAddNewTrayReelResponseItemIntfs")),
    custom = { method, _ -> method.parameterTypes.take(4).contains(USER_CLASS) },
)

/**
 * Replaces the home story tray with a response. If that leaves it empty, the old tray is put back.
 */
internal object RefreshStoryTrayFingerprint : Fingerprint(
    returnType = "Z",
    strings = listOf("ReelStore.populateReelsFromReelTrayResponse"),
)

/**
 * Handles a story tray response and queues remaining reel IDs for tail-loading.
 */
internal object ReelTrayResponseReadyFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("ReelTrayManager.onReelTrayResponseReady - useCache: ", "highlightRewind"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf(), returnType = "Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        // Empty list used when there are no remaining reels.
        opcode(Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = "Ljava/util/AbstractCollection;->addAll(Ljava/util/Collection;)Z",
            location = MatchAfterImmediately(),
        ),
    ),
)

/**
 * Builds the generic user list request also used for the Following list.
 */
internal object UserListRequestFingerprint : Fingerprint(
    parameters = listOf(
        USER_SESSION_CLASS,
        "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;",
        "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;",
        "I", "Z", "Z", "Z", "Z",
    ),
    strings = listOf("max_id", "filter_dismissed_users", "enable_groups"),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT),
        // Response parser.
        fieldAccess(opcode = Opcode.SGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L", USER_SESSION_CLASS),
            location = MatchAfterImmediately(),
        ),
    ),
)

/**
 * Profile request that is run synchronously: sets a callback, then runs the request inline.
 */
internal object InlineProfileRequestFingerprint : Fingerprint(
    parameters = listOf(USER_SESSION_CLASS, "Ljava/lang/String;"),
    returnType = USER_CLASS,
    filters = listOf(
        // Request path and its arguments. The path itself is not always a plain string.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;", "[Ljava/lang/Object;"),
            returnType = "V",
        ),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("L"), returnType = "V"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
    ),
)

/**
 * Request completion, which hands the response to the callback's success method.
 */
internal fun requestFinishFingerprint(requestClass: String, callbackClass: String) = Fingerprint(
    definingClass = requestClass,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("onFinish"),
        string("onSuccess"),
        methodCall(
            definingClass = callbackClass,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
        ),
    ),
)

/**
 * Next page cursor getter of the Pando user list response.
 */
internal fun userListNextMaxIdFingerprint(responseInterface: String) = Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(literal("next_max_id".hashCode())),
    custom = { _, classDef -> responseInterface in classDef.interfaces },
)

/**
 * Session getter of Instagram activities.
 */
internal object ModalActivitySessionFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/modal/ModalActivity;",
    name = "onDestroy",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = IG_FRAGMENT_ACTIVITY_CLASS,
            parameters = listOf(),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        instanceOf(USER_SESSION_CLASS, location = MatchAfterImmediately()),
    ),
)

internal object IgFragmentActivityOnCreateFingerprint : Fingerprint(
    definingClass = IG_FRAGMENT_ACTIVITY_CLASS,
    name = "onCreate",
    parameters = listOf("Landroid/os/Bundle;"),
    returnType = "V",
)

/**
 * Inflates the profile header view group where Edit/Share profile buttons live.
 */
internal object ProfileUserInfoViewBinderFingerprint : Fingerprint(
    filters = listOf(
        string("ProfileUserInfoViewBinder.newView"),
        opcode(Opcode.MOVE_RESULT_OBJECT),
    ),
)

/**
 * Logs profile metadata, starting with whether the viewed profile is the signed-in user's own.
 * The key of that flag is not always a plain string.
 */
internal fun profileRelatedDetailsFingerprint(candidateClasses: Set<String>) = Fingerprint(
    returnType = "V",
    strings = listOf("trigger", "destination"),
    filters = listOf(
        fieldAccess(definingClass = "this", type = "Z", opcode = Opcode.IGET_BOOLEAN),
        string("trigger", location = MatchAfterWithin(2)),
    ),
    custom = { _, classDef -> classDef.type in candidateClasses },
)

/**
 * Binder group for the LoadMore spinner row.
 */
internal object LoadMoreBinderGroupFingerprint : Fingerprint(
    name = "bindView",
    returnType = "V",
    filters = listOf(
        string("null cannot be cast to non-null type com.instagram.ui.widget.loadmore.LoadMoreButton.LoadMoreInterface"),
        opcode(Opcode.CHECK_CAST),
    ),
)

/**
 * Maps a LoadMoreInterface to its display state (loading / failed / hasItems / hasMore).
 */
internal fun loadMoreStateFingerprint(loadMoreInterface: String) = Fingerprint(
    isStatic = true,
    returnType = "Ljava/lang/Integer;",
    parameters = listOf(loadMoreInterface),
    filters = listOf(
        methodCall(definingClass = loadMoreInterface, name = "isLoading", returnType = "Z"),
        methodCall(definingClass = loadMoreInterface, parameters = emptyList(), returnType = "Z"),
        methodCall(definingClass = loadMoreInterface, parameters = emptyList(), returnType = "Z"),
        methodCall(definingClass = loadMoreInterface, parameters = emptyList(), returnType = "Z"),
    ),
)

/**
 * Requests the next home feed page. Its class is the home feed's LoadMoreInterface.
 */
internal object MainFeedLoadMoreFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Map;", "Z"),
    filters = listOf(
        string("cached_feed_item_ids"),
        string("pagination_source"),
        string("feed_recs"),
    ),
)
