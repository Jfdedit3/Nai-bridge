package fr.naibridge.app

/** Same rules as NAIBridge-Windows-DotNet/PostPolicy.cs. */
object PostPolicy {
    /** Trust only the uploader field returned by Rule34, never image tags or metadata. */
    fun allowModified(owner: String?): Boolean =
        owner.equals("RedGod69", ignoreCase = true) || owner.equals("minchillarmy", ignoreCase = true)

    fun acceptMetadata(hasPrompt: Boolean, edited: Boolean, allowModified: Boolean): Boolean =
        hasPrompt && (!edited || allowModified)

    /** Rule34 tags, as in Bridge.Search on Windows. */
    fun searchTags(medium: String?): String =
        "novelai" + when (medium) { "3d" -> " 3d"; "2d" -> " -3d -3d_(artwork)"; else -> "" } + " -loli -shota -young -child"
}
