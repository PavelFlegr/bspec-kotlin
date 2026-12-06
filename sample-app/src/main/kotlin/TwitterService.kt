package com.example.twitter

import io.bspec.annotations.*
import io.bspec.annotations.BspecDsl.assume
import io.bspec.annotations.BspecDsl.call
import io.bspec.annotations.BspecDsl.create
import io.bspec.annotations.BspecDsl.locks
import io.bspec.annotations.BspecDsl.queryList
import io.bspec.annotations.BspecDsl.spawn
import io.bspec.annotations.BspecDsl.tx

@BspecSubsystem("Twitter", layer = "base")
@BspecGroups("InternalSystem", "PublicUser", "Moderator")
@Relation(name = "owns_profile", left = "Actor", right = "Profile")
@Invariant(
    name = "R_COUNTS_NON_NEGATIVE",
    expr = "forall p: Profile => p.post_count >= 0",
)
@Policy(
    resource = "Profile",
    rules = [
        "mutate post_count if actor in PublicUser and owns_profile(actor, self)",
        "mutate state if actor in Moderator",
    ],
)
@Policy(
    resource = "Post",
    rules = [
        "mutate state if actor in PublicUser or actor in Moderator",
    ],
)
object TwitterDomain

@Resource(states = ["Active", "Suspended"], initial = "Active")
class Profile(
    @Unique var handle: String,
    @Pii var email: String,
    var postCount: Int,
) : BspecResource("Active")

@Resource(states = ["Published", "Deleted"], initial = "Published")
class Post(
    @Index var author: Profile,
    var body: String,
    var mediaKey: String,
) : BspecResource("Published")

@ExternalSystem("MediaStore", groups = ["InternalSystem"])
class MediaStoreClient {
    @Action(timeout = "2s", faults = ["MediaRejected"])
    fun uploadAttachment(mediaKey: String) {}
}

@System("TwitterCore", groups = ["InternalSystem"])
class TwitterCoreService(
    private val mediaStore: MediaStoreClient,
) {
    @HelperFn
    fun decrementPostCount(author: Profile) {
        if (author.postCount > 0) {
            author.postCount = author.postCount - 1
        }
    }

    @Permission(
        expr = "actor in PublicUser and owns_profile(actor, author)",
        name = "P_CREATE_POST",
    )
    @Action(
        http = "POST /profiles/{author}/posts",
        idempotentBy = "reqId",
        faults = ["MediaRejected"],
    )
    fun createPost(author: Profile, body: String, mediaKey: String, reqId: String): Post {
        assume(author.state == "Active")
        call(
            retries = 2,
            onError = {
                on("MediaRejected") {
                    tx("LogRejected", locks(author)) {
                        assume(author.state == "Active")
                    }
                }
                on("Timeout") {
                    tx("LogTimeout", locks(author)) {
                        assume(author.state == "Active")
                    }
                }
            },
        ) {
            mediaStore.uploadAttachment(mediaKey)
        }
        lateinit var post: Post
        tx("PublishPost", locks(author)) {
            assume(author.state == "Active")
            author.postCount = author.postCount + 1
            post = create<Post>(
                "author" to author,
                "body" to body,
                "mediaKey" to mediaKey,
                "state" to "Published",
            )
            spawn("TwitterCore.PostPublished", post)
        }
        return post
    }

    @Permission(
        expr = "actor in PublicUser and owns_profile(actor, author)",
        name = "P_DELETE_POST",
    )
    @Action(http = "DELETE /profiles/{author}/posts/{post}")
    fun deletePost(author: Profile, post: Post) {
        tx("DeletePost", locks(author, post)) {
            assume(post.state == "Published")
            post.state = "Deleted"
            decrementPostCount(author)
        }
    }

    @Action(http = "GET /profiles/{author}/posts")
    fun getAuthorPosts(author: Profile): List<Post> {
        return queryList<Post>("author" to author)
    }

    @Permission(
        expr = "actor in Moderator",
        name = "P_SUSPEND_PROFILE",
    )
    @Action(http = "POST /profiles/{target}/suspend")
    fun suspendProfile(target: Profile) {
        tx("SuspendProfile", locks(target)) {
            assume(target.state == "Active")
            target.state = "Suspended"
        }
    }

    @Event(
        name = "PostPublished",
        idempotent = true,
        onState = "Published",
        allStates = ["Published", "Deleted"],
    )
    fun onPostPublished(post: Post) {
        tx("IndexPost", locks(post)) {
            assume(post.state == "Published")
        }
    }
}
