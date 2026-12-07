/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 *
 * Modified for wispy-morphe-tweaks: made independent of the other Piko patches.
 */

package app.wispy.patches.instagram.feedwhitelist

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.wispy.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val EXTENSION_PACKAGE = "Lapp/wispy/extension/instagram/feedwhitelist"
private const val WHITELIST_CLASS = "$EXTENSION_PACKAGE/FeedWhitelist;"
private const val INSTAGRAM_CLASS = "$EXTENSION_PACKAGE/Instagram;"
private const val CALLBACK_CLASS = "$EXTENSION_PACKAGE/FollowingRequestCallback;"
private const val PICKER_CLASS = "$EXTENSION_PACKAGE/FeedWhitelistPicker;"

/** Replaces an extension stub with [smali], using as many registers as it needs. */
private fun replaceStub(name: String, registers: Int, smali: String) {
    val extension = mutableClassDefBy(INSTAGRAM_CLASS)
    val stub = extension.methods.singleOrNull { it.name == name }
        ?: throw PatchException("Missing extension stub $INSTAGRAM_CLASS->$name")
    extension.methods.remove(stub)
    extension.methods.add(
        ImmutableMethod(
            INSTAGRAM_CLASS,
            stub.name,
            stub.parameters,
            stub.returnType,
            stub.accessFlags,
            null,
            null,
            MutableMethodImplementation(registers),
        ).toMutable().apply { addInstructions(0, smali.trimIndent()) },
    )
}

private fun Method.firstReference(opcode: Opcode) =
    implementation?.instructions?.firstOrNull { it.opcode == opcode }

/** Smali reference of a getter without arguments. */
private fun getter(definingClass: String, name: String, returnType: String) = "$definingClass->$name()$returnType"

private val Method.getter get() = getter(definingClass, name, returnType)

/** Runs [read] on the first argument if it is a [receiverType], and returns null otherwise. */
private fun guarded(receiverType: String, read: String) =
    """
    instance-of v0, p0, $receiverType
    if-eqz v0, :wispy_none
    check-cast p0, $receiverType
    $read
    return-object p0
    :wispy_none
    const/4 p0, 0x0
    return-object p0
    """

/** A no-argument getter, guarded so other objects return null. */
private fun guardedGetter(receiverType: String, getter: String) =
    guarded(
        receiverType,
        """
        invoke-virtual {p0}, $getter
        move-result-object p0
        """,
    )

/** Runs [body] on p0 if it is a [receiverType] and returns v0, or false otherwise. */
private fun guardedBoolean(receiverType: String, body: String) =
    """
    instance-of v0, p0, $receiverType
    if-eqz v0, :wispy_false
    check-cast p0, $receiverType
    $body
    return v0
    :wispy_false
    const/4 v0, 0x0
    return v0
    """

@Suppress("unused")
val whitelistFollowedAccountsPatch =
    patch(
        name = "Whitelist followed accounts",
        description = "Adds a button on your profile page to pick followed accounts " +
            "whose home feed posts and stories are the only ones shown, or are hidden.",
        default = true,
    ) {
        compatibleWith(COMPATIBILITY_INSTAGRAM)

        extendWith("extensions/wispy-instagram.mpe")

        execute {
            patchModelGetters()
            patchFeedFiltering()
            patchStoryTray()
            patchFollowingRequest()
            patchProfileButton()
        }
    }

private fun patchModelGetters() {
    // Media of a home feed item.
    val itemType = MainFeedResponseParseFingerprint.instructionMatches[1].methodReference.returnType
    val mediaGetter = classDefBy(itemType).methods.singleOrNull { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.parameterTypes.isEmpty() && method.returnType == MEDIA_CLASS &&
            method.implementation?.instructions?.any { instruction ->
                instruction.opcode == Opcode.INSTANCE_OF &&
                    instruction.getReference<TypeReference>()?.type == MEDIA_CLASS
            } == true
    } ?: throw PatchException("Could not resolve the media getter of $itemType")
    replaceStub("feedItemMedia", 2, guardedGetter(itemType, mediaGetter.getter))

    // Owner of a post and of a story tray reel.
    replaceStub("mediaUser", 2, guardedGetter(MEDIA_CLASS, MediaUserFingerprint.originalMethod.getter))
    val reelUserField = classDefBy(REEL_RESPONSE_ITEM_CLASS).fields.firstOrNull { it.type == USER_CLASS }
        ?: throw PatchException("Could not resolve the user of a story tray reel")
    replaceStub(
        "reelUser",
        2,
        guarded(
            REEL_RESPONSE_ITEM_CLASS,
            "iget-object p0, p0, $REEL_RESPONSE_ITEM_CLASS->${reelUserField.name}:$USER_CLASS",
        ),
    )

    // What is read from a user.
    val userIdName = UserIdFingerprint.instructionMatches.last().methodReference.name
    replaceStub("userId", 2, guardedGetter(USER_CLASS, getter(USER_CLASS, userIdName, "Ljava/lang/String;")))
    replaceStub("username", 2, guardedGetter(USER_CLASS, UsernameFingerprint.originalMethod.getter))
    replaceStub("fullName", 2, guardedGetter(USER_CLASS, FullNameFingerprint.originalMethod.getter))
    replaceStub(
        "profilePictureUrl",
        2,
        guarded(
            USER_CLASS,
            """
            invoke-virtual {p0}, ${ProfilePictureFingerprint.originalMethod.getter}
            move-result-object p0
            if-eqz p0, :wispy_none
            invoke-interface {p0}, $IMAGE_URL_CLASS->getUrl()Ljava/lang/String;
            move-result-object p0
            """,
        ),
    )
}

private fun patchFeedFiltering() {
    // Filter what enters the home feed store. On launch the feed comes from the on-device
    // cache, which never passes through the network response parser.
    ListStoreInsertFingerprint.method.apply {
        val storeBase = definingClass
        val mainFeedStore = MainFeedStoreFingerprint.instructionMatches.last()
            .getInstruction<ReferenceInstruction>().getReference<TypeReference>()!!.type
        if (generateSequence(mainFeedStore) { classDefBy(it).superclass }.none { it == storeBase }) {
            throw PatchException("$mainFeedStore is not a $storeBase list store")
        }

        addInstructionsWithLabels(
            0,
            """
            instance-of v0, p0, $mainFeedStore
            if-eqz v0, :wispy_keep
            invoke-static { p2 }, $WHITELIST_CLASS->isAllowedInFeed(Ljava/lang/Object;)Z
            move-result v0
            if-nez v0, :wispy_keep
            return-void
            """.trimIndent(),
            ExternalLabel("wispy_keep", getInstruction(0)),
        )
    }

    // Auto-load the next Home feed page when a feed whitelist filters out everything
    // on the current page or leaves the LoadMore row visible.
    val loadMoreBinderType = LoadMoreBinderGroupFingerprint.originalClassDef.type
    val loadMoreInterfaceType = LoadMoreBinderGroupFingerprint.instructionMatches.last()
        .getInstruction<ReferenceInstruction>().getReference<TypeReference>()!!.type
    val loadMoreMethod = classDefBy(loadMoreInterfaceType).methods.singleOrNull {
        it.parameterTypes.isEmpty() && it.returnType == "V"
    } ?: throw PatchException("Could not resolve loadMore() on $loadMoreInterfaceType")
    val loadMoreChecks = loadMoreStateFingerprint(loadMoreInterfaceType).instructionMatches
    val isLoadingMethod = loadMoreChecks[0].methodReference
    val isFailedMethod = loadMoreChecks[1].methodReference
    val hasMoreMethod = loadMoreChecks[3].methodReference

    replaceStub(
        "canLoadMore",
        2,
        guardedBoolean(
            loadMoreInterfaceType,
            """
            invoke-interface { p0 }, $isLoadingMethod
            move-result v0
            if-nez v0, :wispy_false
            invoke-interface { p0 }, $isFailedMethod
            move-result v0
            if-nez v0, :wispy_false
            invoke-interface { p0 }, $hasMoreMethod
            move-result v0
            """,
        ),
    )
    replaceStub(
        "triggerLoadMore",
        2,
        """
        instance-of v0, p0, $loadMoreInterfaceType
        if-eqz v0, :wispy_done
        check-cast p0, $loadMoreInterfaceType
        invoke-interface { p0 }, $loadMoreMethod
        :wispy_done
        return-void
        """,
    )

    MainFeedStoreFingerprint.method.apply {
        val instructions = implementation!!.instructions
        val checkCastIndex = instructions.indexOfFirst { instruction ->
            instruction.opcode == Opcode.CHECK_CAST &&
                instruction.getReference<TypeReference>()?.type == loadMoreBinderType
        }
        if (checkCastIndex < 5) {
            throw PatchException("Could not find LoadMore row insertion in MainfeedAdapter.buildModels")
        }
        val binderRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

        // Resolve the Lazy<LoadMoreInterface> register and the empty-store check right above it.
        val lazyGetIndex = (checkCastIndex - 3 downTo (checkCastIndex - 12).coerceAtLeast(0)).firstOrNull { idx ->
            val insn = instructions[idx]
            (insn.opcode == Opcode.INVOKE_INTERFACE || insn.opcode == Opcode.INVOKE_INTERFACE_RANGE) &&
                insn.getReference<MethodReference>()?.name == "getValue"
        } ?: throw PatchException("Could not find Lazy<LoadMoreInterface>.getValue() in MainfeedAdapter.buildModels")
        val lazyInsn = instructions[lazyGetIndex]
        val lazyRegister = when (lazyInsn) {
            is RegisterRangeInstruction -> lazyInsn.startRegister
            is FiveRegisterInstruction -> lazyInsn.registerC
            else -> throw PatchException("Unexpected Lazy.getValue() instruction: ${lazyInsn.opcode}")
        }
        val lazyGetMethod = lazyInsn.getReference<MethodReference>()!!

        val emptyMoveResultIndex = (lazyGetIndex - 1 downTo (lazyGetIndex - 15).coerceAtLeast(0)).firstOrNull { idx ->
            instructions[idx].opcode == Opcode.MOVE_RESULT &&
                idx > 0 && instructions[idx - 1].opcode == Opcode.INVOKE_VIRTUAL &&
                instructions[idx - 1].getReference<MethodReference>()?.returnType == "Z"
        } ?: throw PatchException("Could not find empty-feed check in MainfeedAdapter.buildModels")
        val emptyRegister = getInstruction<OneRegisterInstruction>(emptyMoveResultIndex).registerA

        // Insert bottom-up so indices stay valid.
        addInstruction(
            checkCastIndex + 1,
            "invoke-static/range { v$binderRegister .. v$binderRegister }, $WHITELIST_CLASS->markHomeLoadMoreBinder(Ljava/lang/Object;)V",
        )
        addInstructionsWithLabels(
            emptyMoveResultIndex + 1,
            """
            if-eqz v$emptyRegister, :wispy_not_empty
            invoke-interface/range { v$lazyRegister .. v$lazyRegister }, $lazyGetMethod
            move-result-object t0
            invoke-static { t0 }, $WHITELIST_CLASS->onEmptyHomeFeed(Ljava/lang/Object;)V
            """.trimIndent(),
            ExternalLabel("wispy_not_empty", getInstruction(emptyMoveResultIndex + 1)),
        )
    }
    LoadMoreBinderGroupFingerprint.method.apply {
        val returnIndex = implementation!!.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        if (returnIndex < 0) {
            throw PatchException("Could not find return-void in LoadMoreBinderGroup.bindView")
        }
        addInstruction(
            returnIndex,
            "invoke-static { p0, p3 }, $WHITELIST_CLASS->onLoadMoreBind(Ljava/lang/Object;Ljava/lang/Object;)V",
        )
    }
}

private fun patchStoryTray() {
    // Home story tray, after decoding. The signed-in user is passed so their own story stays.
    PopulateStoryTrayFingerprint.method.apply {
        val userParamIndex = parameterTypes.indexOf(USER_CLASS)
        if (userParamIndex < 0) {
            throw PatchException("Could not resolve the viewer parameter of $this")
        }
        val reelsParamIndex = parameterTypes.indexOf("Ljava/util/List;")
        addInstructions(
            0,
            """
            move-object/from16 v0, p$userParamIndex
            move-object/from16 v1, p$reelsParamIndex
            invoke-static { v0, v1 }, $WHITELIST_CLASS->filterStoryTray(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;
            move-result-object p$reelsParamIndex
            """.trimIndent(),
        )
    }

    // Filter remaining story tray reel IDs so the tail-load spinner doesn't linger
    // when all remaining stories are filtered out.
    ReelTrayResponseReadyFingerprint.let { match ->
        val ifEqzMatch = match.instructionMatches[1]
        val listRegister = ifEqzMatch.getInstruction<OneRegisterInstruction>().registerA
        match.method.addInstructions(
            ifEqzMatch.index,
            """
            invoke-static/range { v$listRegister .. v$listRegister }, $WHITELIST_CLASS->filterRemainingReelIds(Ljava/util/List;)Ljava/util/List;
            move-result-object v$listRegister
            """.trimIndent(),
        )
    }
}

private fun patchFollowingRequest() {
    // The Following list request, its callback and the way Instagram runs a request inline.
    val userListRequest = UserListRequestFingerprint.method
    val requestType = userListRequest.returnType
    val parserType = UserListRequestFingerprint.instructionMatches[1].fieldReference.type

    val setCallback = InlineProfileRequestFingerprint.instructionMatches[1].methodReference
    val runInline = InlineProfileRequestFingerprint.instructionMatches[2].methodReference
    val callbackType = setCallback.parameterTypes.single().toString()

    val onSuccess = requestFinishFingerprint(requestType, callbackType)
        .instructionMatches.last().methodReference.name

    mutableClassDefBy(CALLBACK_CLASS).apply {
        setSuperClass(callbackType)
        (methods.singleOrNull { it.name == "onRequestSuccess" }
            ?: throw PatchException("Missing extension callback method")).name = onSuccess
    }

    replaceStub(
        "executeFollowingRequest",
        16,
        """
        check-cast p0, $USER_SESSION_CLASS
        move-object v0, p0
        move-object v1, p1
        const/4 v2, 0x0
        const/4 v3, 0x0
        move-object v4, p2
        const/4 v5, 0x0
        const/4 v6, 0x0
        const/4 v7, 0x0
        const/4 v8, 0x0
        const/4 v9, 0x0
        const/4 v10, 0x0
        const/4 v11, 0x0
        invoke-static/range { v0 .. v11 }, $userListRequest
        move-result-object v0
        invoke-virtual { v0, p3 }, $requestType->${setCallback.name}($callbackType)V
        invoke-static { v0 }, $runInline
        return-void
        """,
    )

    // Users and next page cursor of the user list response.
    val parseMethod = classDefBy(parserType).methods.singleOrNull { it.name == "unsafeParseFromJson" }
        ?: throw PatchException("Could not resolve the user list response parser")
    val responseType = parseMethod.implementation!!.instructions
        .last { it.opcode == Opcode.NEW_INSTANCE }.getReference<TypeReference>()!!.type
    val responseClass = classDefBy(responseType)
    val itemsGetter = responseClass.methods.singleOrNull {
        it.name == "getItems" && it.parameterTypes.isEmpty()
    } ?: throw PatchException("Could not resolve the user list response items")
    val responseInterface = itemsGetter.firstReference(Opcode.CHECK_CAST)
        ?.getReference<TypeReference>()?.type
        ?: throw PatchException("Could not resolve the user list response interface")

    val nextMaxIdName = userListNextMaxIdFingerprint(responseInterface).originalMethod.name
    val nextMaxIdGetter = responseClass.methods.singleOrNull { method ->
        method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/String;" &&
            method.implementation?.instructions?.any { instruction ->
                instruction.getReference<MethodReference>()?.let {
                    it.definingClass == responseInterface && it.name == nextMaxIdName
                } == true
            } == true
    } ?: throw PatchException("Could not resolve the user list next page cursor")

    replaceStub("responseUsers", 2, guardedGetter(responseType, itemsGetter.getter))
    replaceStub("responseNextMaxId", 2, guardedGetter(responseType, nextMaxIdGetter.getter))

    // The signed-in session of an Instagram activity.
    val sessionGetter = ModalActivitySessionFingerprint.instructionMatches.first().methodReference
    replaceStub(
        "activitySession",
        2,
        guardedGetter(
            IG_FRAGMENT_ACTIVITY_CLASS,
            getter(IG_FRAGMENT_ACTIVITY_CLASS, sessionGetter.name, sessionGetter.returnType),
        ),
    )
    replaceStub(
        "sessionUserId",
        2,
        guardedGetter(USER_SESSION_CLASS, getter(USER_SESSION_CLASS, "getUserId", "Ljava/lang/String;")),
    )
}

private fun patchProfileButton() {
    // Determine whether a profile header belongs to the signed-in user.
    val profileInfoType = ProfileUserInfoViewBinderFingerprint.originalMethod.parameterTypes[1].toString()
    val profileRelatedDetailsClass = ProfileRelatedDetailsFingerprint.originalClassDef
    val profileRelatedDetailsField = classDefBy(profileInfoType).fields
        .last { it.type == profileRelatedDetailsClass.type }
    val isSelfProfileField = profileRelatedDetailsClass.fields.last { it.type == "Z" }
    replaceStub(
        "isSelfProfile",
        2,
        guardedBoolean(
            profileInfoType,
            """
            iget-object p0, p0, $profileRelatedDetailsField
            if-eqz p0, :wispy_false
            iget-boolean v0, p0, $isSelfProfileField
            """,
        ),
    )

    // The app context for the stored selection.
    IgFragmentActivityOnCreateFingerprint.method.addInstruction(
        0,
        "invoke-static/range { p0 .. p0 }, $PICKER_CLASS->onActivityCreate(Landroid/app/Activity;)V",
    )

    // Button in the signed-in user's profile header (near Edit/Share profile and Piko Settings).
    ProfileUserInfoViewBinderFingerprint.method.apply {
        val moveResObj = ProfileUserInfoViewBinderFingerprint.instructionMatches.last().index
        addInstruction(
            moveResObj + 1,
            "invoke-static/range { p1 .. p2 }, $PICKER_CLASS->addProfileHeaderButton(Landroid/view/ViewGroup;Ljava/lang/Object;)V",
        )
    }
}
