/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.profile.hidden

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch;"
private const val PROFILE_FEED_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$ProfileFeed;"
private const val PROFILE_POSTS_FEED_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$ProfilePostsFeed;"
private const val PAGE_PARAMS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$PageParams;"
private const val PAGE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$Page;"
private const val NO_CONTENT_BANNER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$NoContentBanner;"
private const val DEPENDENCIES_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$Dependencies;"
private const val SEARCH_DATA_SOURCE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchDataSource;"
private const val SEARCH_SUCCESS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchSuccess;"
private const val SEARCH_RESULTS_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchResults;"
private const val SEARCH_COMMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchComment;"
private const val SEARCH_COMMENT_CONTENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchCommentContent;"
private const val SEARCH_COMMENT_POST_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$SearchCommentPost;"
private const val FEED_ELEMENT_MAPPER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$FeedElementMapper;"
private const val RESUMABLE_CONTINUATION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$ResumableContinuation;"
private const val RESULT_CONTINUATION_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$ResultContinuation;"

private const val ORIGIN_ELEMENT_CLASS = "Lcom/reddit/domain/model/search/OriginElement;"
private const val ORIGIN_PAGE_TYPE_CLASS = "Lcom/reddit/domain/model/search/OriginPageType;"
private const val SEARCH_SOURCE_CLASS = "Lcom/reddit/domain/model/search/SearchSource;"
private const val VOTE_STATE_CLASS = "Lcom/reddit/type/VoteState;"

@Suppress("unused")
val showHiddenProfileActivityPatch = patch(
    name = "Show hidden profile activity",
    description = "Adds an option to show the posts and comments of profiles that hide them, in the " +
        "Posts and Comments tabs of the profile. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Show hidden profile activity' requires Reddit 2026.40.0 or newer"
            )
        }

        // Must be first, because the search dependency is found by the only interface of its class.
        hookDependencies()
        addFeedInterfaces()
        addSearchInterfaces()
        addSearchCommentInterfaces()
        addContinuationInterfaces()

        LoadPostsPageFingerprint.let {
            val layoutProviderField = it.instructionMatches[1].fieldReference
            val getLayoutMethod = it.instructionMatches[2].methodReference

            if (validate) {
                check(layoutProviderField.type == getLayoutMethod.definingClass) {
                    "Unexpected feed layout provider: $layoutProviderField"
                }
            }

            it.classDef.apply {
                addPatchInterface(PROFILE_POSTS_FEED_INTERFACE, "patch_loadPage", it.method)
                addPatchInterface(
                    PROFILE_POSTS_FEED_INTERFACE,
                    "patch_removeDuplicates",
                    it.instructionMatches[3].methodReference
                )
                addPatchInterface(
                    PROFILE_POSTS_FEED_INTERFACE,
                    "patch_getLayout",
                    """
                        iget-object v0, p0, $layoutProviderField
                        invoke-interface { v0 }, $getLayoutMethod
                        move-result-object v0
                        return-object v0
                    """
                )
            }

            it.method.addInstructions(
                0,
                """
                    invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->loadPage($PROFILE_FEED_INTERFACE${PAGE_PARAMS_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object t0
                    if-eqz t0, :original
                    return-object t0
                    :original
                    nop
                """
            )
        }

        LoadCommentsPageFingerprint.let {
            it.classDef.apply {
                addPatchInterface(PROFILE_FEED_INTERFACE, "patch_loadPage", it.method)
                addPatchInterface(
                    PROFILE_FEED_INTERFACE,
                    "patch_removeDuplicates",
                    it.instructionMatches[1].methodReference
                )
            }

            it.method.addInstructions(
                0,
                """
                    invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->loadPage($PROFILE_FEED_INTERFACE${PAGE_PARAMS_INTERFACE}Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object t0
                    if-eqz t0, :original
                    return-object t0
                    :original
                    nop
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun addFeedInterfaces() {
    PageParamsToStringFingerprint.let {
        it.classDef.apply {
            addPatchInterface(PAGE_PARAMS_INTERFACE, "patch_getKey", it.instructionMatches[1].fieldReference)
            addPatchInterface(PAGE_PARAMS_INTERFACE, "patch_getFeedSize", it.instructionMatches[3].fieldReference)
        }
    }

    PageToStringFingerprint.let {
        val sortField = it.instructionMatches[3].fieldReference
        val adDistanceField = it.instructionMatches[5].fieldReference
        val prefetchDistanceField = it.instructionMatches[7].fieldReference
        val constructor = PageConstructorFingerprint.method

        it.classDef.apply {
            addPatchInterface(PAGE_INTERFACE, "patch_getElements", it.instructionMatches[2].fieldReference)
            addPatchInterface(
                PAGE_INTERFACE,
                "patch_copy",
                """
                    new-instance v0, ${constructor.definingClass}
                    move-object v1, p1
                    move-object v2, p2
                    iget-object v3, p0, $sortField
                    iget-object v4, p0, $adDistanceField
                    iget-object v5, p0, $prefetchDistanceField
                    invoke-static { }, Ljava/util/Collections;->emptyList()Ljava/util/List;
                    move-result-object v6
                    invoke-direct/range { v0 .. v6 }, $constructor
                    return-object v0
                """
            )
        }
    }

    NoContentBannerToStringFingerprint.let {
        it.classDef.apply {
            addPatchInterface(NO_CONTENT_BANNER_INTERFACE, "patch_getType", it.instructionMatches[1].fieldReference)
            addPatchInterface(NO_CONTENT_BANNER_INTERFACE, "patch_getUsername", it.instructionMatches[3].fieldReference)
        }
    }

    GetFeedElementsFingerprint.let {
        val labelField = it.instructionMatches[0].fieldReference
        val stateConstructor = it.instructionMatches[1].methodReference

        it.classDef.apply {
            addPatchInterface(FEED_ELEMENT_MAPPER_INTERFACE, "patch_getFeedElements", it.method)
            addPatchInterface(
                FEED_ELEMENT_MAPPER_INTERFACE,
                "patch_createState",
                """
                    check-cast p1, ${stateConstructor.parameterTypes[1]}
                    new-instance v0, ${stateConstructor.definingClass}
                    invoke-direct { v0, p0, p1 }, $stateConstructor
                    # Marked as resumed, so the method uses this state instead of creating its own.
                    const/high16 v1, -0x80000000
                    iput v1, v0, $labelField
                    return-object v0
                """
            )
        }
    }
}

private fun addSearchInterfaces() {
    SearchPostsFingerprint.let {
        val labelField = it.instructionMatches[0].fieldReference
        val stateConstructor = it.instructionMatches[1].methodReference
        val contextConstructor = SearchContextConstructorFingerprint.method
        val correlationConstructor = SearchCorrelationConstructorFingerprint.method
        // Newer versions have one more parameter at the end.
        val correlationLastRegister = correlationConstructor.parameterTypes.size

        it.classDef.apply {
            addPatchInterface(SEARCH_DATA_SOURCE_INTERFACE, "patch_searchPosts", it.method)
            addPatchInterface(
                SEARCH_DATA_SOURCE_INTERFACE,
                "patch_createSearchPostsState",
                """
                    check-cast p1, ${stateConstructor.parameterTypes[1]}
                    new-instance v0, ${stateConstructor.definingClass}
                    invoke-direct { v0, p0, p1 }, $stateConstructor
                    # Marked as resumed, so the method uses this state instead of creating its own.
                    const/high16 v1, -0x80000000
                    iput v1, v0, $labelField
                    return-object v0
                """
            )
            addPatchInterface(
                SEARCH_DATA_SOURCE_INTERFACE,
                "patch_createSearchContext",
                """
                    # Where the search comes from. The id is also used as impression and conversation id.
                    new-instance v0, ${correlationConstructor.definingClass}
                    move-object/from16 v1, p1
                    sget-object v2, $ORIGIN_ELEMENT_CLASS->SEARCH_BAR:$ORIGIN_ELEMENT_CLASS
                    sget-object v3, $ORIGIN_PAGE_TYPE_CLASS->ANSWERS:$ORIGIN_PAGE_TYPE_CLASS
                    new-instance v4, $SEARCH_SOURCE_CLASS
                    const-string v5, "search"
                    invoke-direct { v4, v5 }, $SEARCH_SOURCE_CLASS-><init>(Ljava/lang/String;)V
                    move-object/from16 v5, p1
                    move-object/from16 v6, p1
                    const/4 v7, 0x0
                    const/4 v8, 0x0
                    invoke-direct/range { v0 .. v$correlationLastRegister }, $correlationConstructor

                    new-instance v1, ${contextConstructor.definingClass}
                    const/4 v2, 0x0
                    const/4 v3, 0x0
                    const/4 v4, 0x0
                    const/4 v5, 0x0
                    const/4 v6, 0x0
                    const/4 v7, 0x0
                    const/4 v8, 0x0
                    const/4 v9, 0x0
                    const/4 v10, 0x0
                    const/4 v11, 0x0
                    move-object v12, v0
                    const/4 v13, 0x0
                    const/4 v14, 0x0
                    const/4 v15, 0x0
                    # Use the default value of all parameters that have one.
                    const/16 v16, -0x1
                    invoke-direct/range { v1 .. v16 }, $contextConstructor
                    return-object v1
                """
            )
        }
    }

    SearchCommentsFingerprint.let {
        val labelField = it.instructionMatches[0].fieldReference
        val stateConstructor = it.instructionMatches[1].methodReference

        it.classDef.apply {
            addPatchInterface(SEARCH_DATA_SOURCE_INTERFACE, "patch_searchComments", it.method)
            addPatchInterface(
                SEARCH_DATA_SOURCE_INTERFACE,
                "patch_createSearchCommentsState",
                """
                    check-cast p1, ${stateConstructor.parameterTypes[1]}
                    new-instance v0, ${stateConstructor.definingClass}
                    invoke-direct { v0, p0, p1 }, $stateConstructor
                    # Marked as resumed, so the method uses this state instead of creating its own.
                    const/high16 v1, -0x80000000
                    iput v1, v0, $labelField
                    return-object v0
                """
            )
        }
    }

    SearchSuccessConstructorFingerprint.let {
        it.classDef.addPatchInterface(
            SEARCH_SUCCESS_INTERFACE,
            "patch_getSearchData",
            it.instructionMatches.first().fieldReference
        )
    }

    SearchResultsToStringFingerprint.let {
        it.classDef.apply {
            addPatchInterface(SEARCH_RESULTS_INTERFACE, "patch_getCursor", it.instructionMatches[1].fieldReference)
            addPatchInterface(SEARCH_RESULTS_INTERFACE, "patch_getResults", it.instructionMatches[2].fieldReference)
        }
    }
}

private fun addSearchCommentInterfaces() {
    SearchCommentToStringFingerprint.let {
        val elementConstructor = CommentElementConstructorFingerprint.method
        val holderConstructor = CommentHolderElementConstructorFingerprint.method

        it.classDef.apply {
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_getId", it.instructionMatches[1].fieldReference)
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_getCreatedAtSeconds", it.instructionMatches[3].fieldReference)
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_getScore", it.instructionMatches[5].fieldReference)
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_isScoreHidden", it.instructionMatches[7].fieldReference)
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_getContent", it.instructionMatches[9].fieldReference)
            addPatchInterface(SEARCH_COMMENT_INTERFACE, "patch_getPost", it.instructionMatches[11].fieldReference)
            addPatchInterface(
                SEARCH_COMMENT_INTERFACE,
                "patch_createFeedElement",
                """
                    new-instance v0, ${elementConstructor.definingClass}
                    move-object/from16 v1, p1
                    move-object/from16 v2, p2
                    move-object/from16 v3, p3
                    move-object/from16 v4, p4
                    move-object/from16 v5, p5
                    move-object/from16 v6, p6
                    move-object/from16 v7, p7
                    sget-object v8, $VOTE_STATE_CLASS->NONE:$VOTE_STATE_CLASS
                    const/4 v9, 0x0
                    const/4 v10, 0x0
                    invoke-direct/range { v0 .. v10 }, $elementConstructor

                    new-instance v2, ${holderConstructor.definingClass}
                    const/4 v3, 0x0
                    invoke-direct { v2, v1, v0, v3 }, $holderConstructor
                    return-object v2
                """
            )
        }
    }

    SearchCommentContentToStringFingerprint.let {
        it.classDef.addPatchInterface(
            SEARCH_COMMENT_CONTENT_INTERFACE,
            "patch_getMarkdown",
            it.instructionMatches[1].fieldReference
        )
    }

    SearchCommentPostToStringFingerprint.let {
        it.classDef.apply {
            addPatchInterface(SEARCH_COMMENT_POST_INTERFACE, "patch_getPostId", it.instructionMatches[1].fieldReference)
            addPatchInterface(SEARCH_COMMENT_POST_INTERFACE, "patch_getTitle", it.instructionMatches[4].fieldReference)
            addPatchInterface(SEARCH_COMMENT_POST_INTERFACE, "patch_getSubreddit", it.instructionMatches[7].fieldReference)
        }
    }
}

private fun addContinuationInterfaces() {
    ContinuationInterceptedFingerprint.let {
        val interceptedMethod = it.method
        val continuationInterface = interceptedMethod.returnType

        it.classDef.addPatchInterface(
            RESUMABLE_CONTINUATION_INTERFACE,
            "patch_resume",
            """
                invoke-virtual { p0 }, $interceptedMethod
                move-result-object v0
                invoke-interface { v0, p1 }, $continuationInterface->resumeWith(Ljava/lang/Object;)V
                return-void
            """
        )

        // Reddit renames the Kotlin Continuation interface.
        mutableClassDefBy(RESULT_CONTINUATION_CLASS).interfaces.add(continuationInterface)
    }
}

/**
 * The dependency component has the search data source and the feed element mapper.
 */
private fun hookDependencies() {
    // The dependencies are used in many places, and all of them read the same field.
    val searchMatches = SearchDependencyFingerprint.matchAll().map { it.instructionMatches }
    val searchField = searchMatches.first()[0].fieldReference
    val getSearchMethod = searchMatches.first()[1].methodReference
    val mapperMatches = FeedElementMapperDependencyFingerprint.matchAll().map { it.instructionMatches }
    val mapperField = mapperMatches.first()[0].fieldReference
    val getMapperMethod = mapperMatches.first()[1].methodReference

    if (validate) {
        check(searchMatches.all { it[0].fieldReference == searchField }) {
            "Found more than one search dependency"
        }
        check(mapperMatches.all { it[0].fieldReference == mapperField }) {
            "Found more than one feed element mapper dependency"
        }
        check(searchField.definingClass == mapperField.definingClass) {
            "Search and feed element mapper are not in the same component: $searchField $mapperField"
        }
    }

    mutableClassDefBy(searchField.definingClass).apply {
        addPatchInterface(
            DEPENDENCIES_INTERFACE,
            "patch_getSearch",
            """
                iget-object v0, p0, $searchField
                invoke-virtual { v0 }, $getSearchMethod
                move-result-object v0
                check-cast v0, $SEARCH_DATA_SOURCE_INTERFACE
                return-object v0
            """
        )
        addPatchInterface(
            DEPENDENCIES_INTERFACE,
            "patch_getMapper",
            """
                iget-object v0, p0, $mapperField
                invoke-virtual { v0 }, $getMapperMethod
                move-result-object v0
                check-cast v0, $FEED_ELEMENT_MAPPER_INTERFACE
                return-object v0
            """
        )
    }

    CreatePostsFeedFingerprint.let {
        val componentMatch = it.instructionMatches.last()
        val componentRegister = componentMatch.getInstruction<TwoRegisterInstruction>().registerA

        it.method.addInstruction(
            componentMatch.index + 1,
            "invoke-static { v$componentRegister }, $EXTENSION_CLASS->setDependencies($DEPENDENCIES_INTERFACE)V"
        )
    }

    CreateCommentsFeedFingerprint.let {
        val componentMatch = it.instructionMatches.last()
        val componentRegister = componentMatch.getInstruction<TwoRegisterInstruction>().registerA

        it.method.addInstruction(
            componentMatch.index + 1,
            "invoke-static { v$componentRegister }, $EXTENSION_CLASS->setDependencies($DEPENDENCIES_INTERFACE)V"
        )
    }
}
