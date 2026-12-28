/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7238
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.profile.hidden

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch;"

private fun extensionInterface(name: String) =
    $$"Lapp/morphe/extension/reddit/patches/ShowHiddenProfileActivityPatch$$${name};"

private val PROFILE_FEED = extensionInterface("ProfileFeed")
private val PAGE_PARAMS = extensionInterface("PageParams")
private val PAGE = extensionInterface("Page")
private val NO_CONTENT_BANNER = extensionInterface("NoContentBanner")
private val DEPENDENCIES = extensionInterface("Dependencies")
private val SEARCH_DATA_SOURCE = extensionInterface("SearchDataSource")
private val SEARCH_RESULTS = extensionInterface("SearchResults")
private val SEARCH_COMMENT = extensionInterface("SearchComment")
private val FEED_ELEMENT_MAPPER = extensionInterface("FeedElementMapper")
private val SEARCH_SUCCESS = extensionInterface("SearchSuccess")
private val INTERCEPTABLE = extensionInterface("Interceptable")
private val RESULT_CONTINUATION = extensionInterface("ResultContinuation")

private const val COROUTINE_SUSPENDED_CLASS = "Lkotlin/coroutines/intrinsics/CoroutineSingletons;"

@Suppress("unused")
val showHiddenProfileActivityPatch = bytecodePatch(
    name = "Show hidden profile activity",
    description = "Adds an option to show the posts and comments of profiles that hide them, in the " +
        "Posts and Comments tabs of the profile. This patch works with Reddit 2026.47.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_47_0_or_greater) {
            Logger.getLogger(this::class.java.name)
                .info("Show hidden profile activity requires Reddit 2026.47.0 or newer")
            return@execute
        }

        val postsLoader = PostsLoaderFingerprint.method
        val commentsLoader = CommentsLoaderFingerprint.method
        val continuationClass = postsLoader.parameterTypes[1].toString()
        val postsState = PostsLoaderFingerprint.instructionMatches[1].methodReference.definingClass
        val commentsState = CommentsLoaderFingerprint.instructionMatches[1].methodReference.definingClass

        addModelInterfaces()
        addCommentInterface()
        // Read before an interface of the extension is added to the same class.
        val searchType = SearchPostsFingerprint.classDef.interfaces.singleOrNull()
            ?: throw PatchException("Could not find the search data source interface")
        addSearchInterfaces(continuationClass)
        addContinuationInterfaces(continuationClass)

        // The dependency component holds the search data source and the post mapper.
        val mapperClass = FeedElementMapperFingerprint.method.definingClass
        val (searchField, searchGetValue) = lazyDependency(searchType)
        val (mapperField, mapperGetValue) = lazyDependency(mapperClass)
        val componentClass = searchField.definingClass
        if (mapperField.definingClass != componentClass) {
            throw PatchException("Search and mapper are not dependencies of one component")
        }
        mutableClassDefBy(componentClass).apply {
            addLazyGetter("patch_getSearch", searchField, searchGetValue)
            addLazyGetter("patch_getMapper", mapperField, mapperGetValue)
        }

        listOf(
            Triple(postsLoader, postsState, "loadPosts"),
            Triple(commentsLoader, commentsState, "loadComments")
        ).forEach { (loader, state, hook) ->
            captureComponent(loader.definingClass, componentClass)

            mutableClassDefBy(loader.definingClass)
                .addPatchInterface(PROFILE_FEED, "patch_load", loader as MethodReference)

            loader.addInstructionsWithLabels(
                0,
                """
                    # A resumed load passes its own state object and no parameters.
                    move-object/from16 v0, p2
                    instance-of v0, v0, $state
                    if-nez v0, :original
                    invoke-static/range { p0 .. p2 }, $EXTENSION_CLASS->$hook($PROFILE_FEED${PAGE_PARAMS}Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v0
                    if-eqz v0, :original
                    return-object v0
                    :original
                    nop
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun BytecodePatchContext.addModelInterfaces() {
    PageParamsToStringFingerprint.let {
        it.classDef.addPatchInterface(PAGE_PARAMS, "patch_getKey", it.instructionMatches[1].fieldReference)
    }

    NoContentBannerToStringFingerprint.let {
        it.classDef.addPatchInterface(NO_CONTENT_BANNER, "patch_getType", it.instructionMatches[2].fieldReference)
        it.classDef.addPatchInterface(NO_CONTENT_BANNER, "patch_getUsername", it.instructionMatches[4].fieldReference)
    }

    SearchResultsToStringFingerprint.let {
        it.classDef.addPatchInterface(SEARCH_RESULTS, "patch_getCursor", it.instructionMatches[1].fieldReference)
        it.classDef.addPatchInterface(SEARCH_RESULTS, "patch_getResults", it.instructionMatches[2].fieldReference)
    }

    PageToStringFingerprint.let {
        val elements = it.instructionMatches[2].fieldReference
        val sort = it.instructionMatches[3].fieldReference
        val adDistance = it.instructionMatches[5].fieldReference
        val prefetchDistance = it.instructionMatches[7].fieldReference
        val type = it.classDef.type

        it.classDef.apply {
            addPatchInterface(PAGE, "patch_getElements", elements)
            addPatchInterface(
                PAGE,
                "patch_copy",
                """
                    new-instance v0, $type
                    move-object v1, p1
                    move-object v2, p2
                    iget-object v3, p0, $sort
                    iget-object v4, p0, $adDistance
                    iget-object v5, p0, $prefetchDistance
                    invoke-static { }, Ljava/util/Collections;->emptyList()Ljava/util/List;
                    move-result-object v6
                    invoke-direct/range { v0 .. v6 }, $type-><init>(Ljava/util/List;Ljava/lang/String;${sort.type}Ljava/lang/Integer;Ljava/lang/Integer;Ljava/util/List;)V
                    return-object v0
                """
            )
        }
    }
}

/** Lets a comment found by search create the element the Comments tab shows. */
private fun BytecodePatchContext.addCommentInterface() {
    val match = SearchCommentToStringFingerprint
    val id = match.instructionMatches[1].fieldReference
    val createdAt = match.instructionMatches[3].fieldReference
    val score = match.instructionMatches[5].fieldReference
    val scoreHidden = match.instructionMatches[7].fieldReference
    val content = match.instructionMatches[9].fieldReference
    val postInfo = match.instructionMatches[11].fieldReference

    val markdown = SearchCommentContentToStringFingerprint.instructionMatches[1].fieldReference
    val postId = SearchPostInfoToStringFingerprint.instructionMatches[1].fieldReference
    val title = SearchPostInfoToStringFingerprint.instructionMatches[4].fieldReference
    val subreddit = SearchPostInfoToStringFingerprint.instructionMatches[6].fieldReference

    val element = CommentFeedElementToStringFingerprint.classDef
    val elementConstructor = element.constructor(10)
    val holder = CommentHolderElementToStringFingerprint.classDef
    val holderConstructor = holder.constructor(3)
    val voteState = "Lcom/reddit/type/VoteState;"

    match.classDef.addPatchInterface(
        SEARCH_COMMENT,
        "patch_toFeedElement",
        """
            # Identifier.
            iget-object v1, p0, $id
            const-string v0, "t1_"
            invoke-virtual { v1, v0 }, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
            move-result v2
            if-nez v2, :has_comment_prefix
            invoke-virtual { v0, v1 }, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v1
            :has_comment_prefix

            iget-wide v2, p0, $createdAt
            invoke-static { v2, v3 }, Ljava/time/Instant;->ofEpochSecond(J)Ljava/time/Instant;
            move-result-object v2

            const/4 v3, 0x0
            iget-boolean v0, p0, $scoreHidden
            if-nez v0, :score_hidden
            iget v0, p0, $score
            int-to-float v0, v0
            invoke-static { v0 }, Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;
            move-result-object v3
            :score_hidden

            const/4 v4, 0x0
            iget-object v0, p0, $content
            if-eqz v0, :no_content
            iget-object v4, v0, $markdown
            :no_content

            iget-object v8, p0, $postInfo
            iget-object v5, v8, $subreddit
            iget-object v6, v8, $postId
            const-string v0, "t3_"
            invoke-virtual { v6, v0 }, Ljava/lang/String;->startsWith(Ljava/lang/String;)Z
            move-result v7
            if-nez v7, :has_post_prefix
            invoke-virtual { v0, v6 }, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v6
            :has_post_prefix
            iget-object v7, v8, $title

            sget-object v8, $voteState->NONE:$voteState
            const/4 v9, 0x0
            const/4 v10, 0x0

            new-instance v0, ${element.type}
            invoke-direct/range { v0 .. v10 }, $elementConstructor

            new-instance v2, ${holder.type}
            const/4 v3, 0x0
            invoke-direct { v2, v1, v0, v3 }, $holderConstructor
            return-object v2
        """
    )
}

/**
 * Creates the state object of a suspend method in the given register, completing to the
 * continuation. The method then uses this state instead of creating its own, which allows calling
 * it without being a suspend method. Uses the two registers after the given one.
 */
private fun createState(
    suspendMethod: Match,
    register: Int,
    continuation: String,
    continuationClass: String
): String {
    val label = suspendMethod.instructionMatches[0].fieldReference
    val constructor = suspendMethod.instructionMatches[1].methodReference

    return """
        move-object/from16 v${register + 1}, p0
        move-object/from16 v${register + 2}, $continuation
        check-cast v${register + 2}, $continuationClass
        new-instance v$register, ${constructor.definingClass}
        invoke-direct { v$register, v${register + 1}, v${register + 2} }, $constructor
        # The high bit is how the method recognizes the state it must use.
        const/high16 v${register + 1}, -0x80000000
        iput v${register + 1}, v$register, $label
    """
}

private fun BytecodePatchContext.addSearchInterfaces(continuationClass: String) {
    val searchPosts = SearchPostsFingerprint.method
    val searchComments = SearchCommentsFingerprint.method
    val searchContext = searchPosts.parameterTypes[1].toString()

    // Kotlin constructor with default arguments. The last parameter tells which are not given.
    val searchContextConstructor = mutableClassDefBy(searchContext).methods.single { method ->
        method.name == "<init>" && method.parameterTypes.lastOrNull()?.toString() == "I"
    }
    val searchPackage = "Lcom/reddit/domain/model/search/"
    val searchCorrelation = "${searchPackage}SearchCorrelation;"
    val searchSource = "${searchPackage}SearchSource;"
    val originElement = "${searchPackage}OriginElement;"
    val originPageType = "${searchPackage}OriginPageType;"
    val query = "${searchPackage}Query;"
    val filterValues = "Lcom/reddit/search/domain/model/FilterValues;"
    val sortType = "Lcom/reddit/search/domain/model/SearchSortType;"
    val timeFrame = "Lcom/reddit/search/domain/model/SearchSortTimeFrame;"
    val correlationIndex = searchContextConstructor.parameterTypes.indexOfFirst {
        it.toString() == searchCorrelation
    }
    val parameterCount = searchContextConstructor.parameterTypes.size

    // Where the search came from. Newer versions have more parameters after the ids, all optional.
    val correlationConstructor = mutableClassDefBy(searchCorrelation).methods.single { method ->
        method.name == "<init>" &&
            method.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;" &&
            method.parameterTypes.last().toString() != "Lkotlin/jvm/internal/DefaultConstructorMarker;"
    }
    val correlationEnd = 10 + correlationConstructor.parameterTypes.size

    // Built in v10 and up. p2 is the search id.
    val createCorrelation = """
        new-instance v10, $searchCorrelation
        move-object/from16 v11, p2
        sget-object v12, $originElement->SEARCH_BAR:$originElement
        sget-object v13, $originPageType->ANSWERS:$originPageType
        new-instance v14, $searchSource
        const-string v15, "search"
        invoke-direct { v14, v15 }, $searchSource-><init>(Ljava/lang/String;)V
        move-object/from16 v15, v11
        move-object/from16 v16, v11
        ${(17..correlationEnd).joinToString("\n") { "const/16 v$it, 0x0" }}
        invoke-direct/range { v10 .. v$correlationEnd }, $correlationConstructor
    """

    // The context of the search, built in v20 and up and left in v2.
    fun createSearchContext(): String {
        val first = 20
        val nulls = (1 until parameterCount).joinToString("\n") { "const/16 v${first + it}, 0x0" }
        return """
            $nulls
            move-object/16 v${first + 1 + correlationIndex}, v10
            const/16 v${first + parameterCount}, -0x1
            new-instance v$first, $searchContext
            invoke-direct/range { v$first .. v${first + parameterCount} }, $searchContextConstructor
            move-object/16 v2, v$first
        """
    }

    // Newest first search of the query in p1, built in v8 to v17 and left in v3.
    val createFilters = """
        new-instance v8, $filterValues
        invoke-static/range { p1 .. p1 }, $query->from(Ljava/lang/String;)$query
        move-result-object v9
        sget-object v10, $sortType->NEW:$sortType
        const/16 v11, 0x0
        const/16 v12, 0x0
        invoke-static { }, Ljava/util/Collections;->emptyList()Ljava/util/List;
        move-result-object v13
        move-object/from16 v14, v13
        const/16 v15, 0x0
        invoke-static { }, Ljava/util/Collections;->emptyMap()Ljava/util/Map;
        move-result-object v16
        move-object/from16 v17, v13
        invoke-direct/range { v8 .. v17 }, $filterValues-><init>($query$sortType${timeFrame}ZLjava/util/List;Ljava/util/List;Ljava/lang/String;Ljava/util/Map;Ljava/util/List;)V
        move-object/from16 v3, v8
    """

    // The arguments of the call are the data source, query, context, filters, cursor, the page
    // size for posts, and the state.
    fun searchSmali(suspendMethod: Match, method: Method, pageSize: String?, continuation: String): String {
        val stateRegister = if (pageSize == null) 5 else 6

        return """
            $createCorrelation
            ${createSearchContext()}
            $createFilters
            move-object/from16 v0, p0
            move-object/from16 v1, p1
            move-object/from16 v4, p3
            ${if (pageSize == null) "" else "move-object/from16 v5, $pageSize"}
            ${createState(suspendMethod, stateRegister, continuation, continuationClass)}
            invoke-virtual/range { v0 .. v$stateRegister }, $method
            move-result-object v0
            return-object v0
        """
    }

    val searchPostsSmali = searchSmali(SearchPostsFingerprint.match(), searchPosts, "p4", "p5")
    val searchCommentsSmali = searchSmali(SearchCommentsFingerprint.match(), searchComments, null, "p4")

    SearchPostsFingerprint.classDef.apply {
        addPatchInterface(SEARCH_DATA_SOURCE, "patch_searchPosts", searchPostsSmali)
        addPatchInterface(SEARCH_DATA_SOURCE, "patch_searchComments", searchCommentsSmali)
    }

    val resultsClass = SearchResultsToStringFingerprint.classDef.type
    val wrapperClass = searchSuccessFingerprint(resultsClass)
        .instructionMatches[2].methodReference.definingClass
    wrappedValueFingerprint(wrapperClass).let {
        it.classDef.addPatchInterface(SEARCH_SUCCESS, "patch_getSearchData", it.instructionMatches[0].fieldReference)
    }

    FeedElementMapperFingerprint.let {
        val method = it.method
        val feedLayout = method.parameterTypes[1].toString()
        val createMapperState = createState(it.match(), 3, "p2", continuationClass)

        it.classDef.addPatchInterface(
            FEED_ELEMENT_MAPPER,
            "patch_getFeedElements",
            """
                $createMapperState
                move-object/from16 v0, p0
                move-object/from16 v1, p1
                sget-object v2, $feedLayout->CARD:$feedLayout
                invoke-virtual/range { v0 .. v3 }, $method
                move-result-object v0
                return-object v0
            """
        )
    }
}

/** Lets the continuation of the extension receive results of the app, and resume the app. */
private fun BytecodePatchContext.addContinuationInterfaces(continuationClass: String) {
    mutableClassDefBy(RESULT_CONTINUATION).addPatchInterface(
        continuationClass,
        "getContext",
        """
            iget-object v0, p0, $RESULT_CONTINUATION->caller:Ljava/lang/Object;
            check-cast v0, $continuationClass
            invoke-interface { v0 }, $continuationClass->getContext()Lkotlin/coroutines/CoroutineContext;
            move-result-object v0
            return-object v0
        """
    )

    ContinuationInterceptedFingerprint.let {
        it.classDef.addPatchInterface(INTERCEPTABLE, "patch_intercepted", it.method as MethodReference)
    }

    Fingerprint(
        definingClass = EXTENSION_CLASS,
        name = "coroutineSuspended"
    ).method.addInstructions(
        0,
        """
            sget-object v0, $COROUTINE_SUSPENDED_CLASS->COROUTINE_SUSPENDED:$COROUTINE_SUSPENDED_CLASS
            return-object v0
        """
    )

    Fingerprint(
        definingClass = EXTENSION_CLASS,
        name = "resume"
    ).method.addInstructions(
        0,
        """
            check-cast p0, $continuationClass
            invoke-interface { p0, p1 }, $continuationClass->resumeWith(Ljava/lang/Object;)V
        """
    )
}

/**
 * @return The component field holding a lazy dependency of the type, and the method that gets it.
 */
private fun BytecodePatchContext.lazyDependency(type: String): Pair<FieldReference, MethodReference> {
    val matches = lazyDependencyFingerprint(type).matchAll()
    val fields = matches.map { it.instructionMatches[0].fieldReference }
    if (fields.distinctBy { it.toString() }.size != 1) {
        throw PatchException("Expected one dependency of type $type, found: ${fields.distinct()}")
    }
    return fields.first() to matches.first().instructionMatches[1].methodReference
}

private fun MutableClass.addLazyGetter(
    methodName: String,
    field: FieldReference,
    getValue: MethodReference
) {
    addPatchInterface(
        DEPENDENCIES,
        methodName,
        """
            iget-object v0, p0, $field
            invoke-virtual { v0 }, $getValue
            move-result-object v0
            return-object v0
        """
    )
}

/** Hands the component to the extension where it creates the data source of a profile tab. */
private fun BytecodePatchContext.captureComponent(dataSourceClass: String, componentClass: String) {
    profileFeedFactoryFingerprint(dataSourceClass).let {
        it.method.apply {
            val readIndex = indexOfFirstInstructionReversedOrThrow(it.instructionMatches.first().index) {
                opcode == Opcode.IGET_OBJECT &&
                    ((this as ReferenceInstruction).reference as FieldReference).definingClass == componentClass
            }
            val register = getInstruction<TwoRegisterInstruction>(readIndex).registerB

            addInstructions(
                readIndex,
                "invoke-static/range { v$register .. v$register }, " +
                    "$EXTENSION_CLASS->setDependencies($DEPENDENCIES)V"
            )
        }
    }
}

private fun MutableClass.constructor(parameters: Int) =
    methods.single { it.name == "<init>" && it.parameterTypes.size == parameters }
