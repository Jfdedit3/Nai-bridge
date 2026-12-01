using System.Text.Json.Nodes;

namespace NAIBridge.Linux;

internal static class PostPolicy
{
    // Trust only the uploader field returned by Rule34, never image tags or metadata.
    internal static bool AllowModified(JsonNode? post) =>
        post?["owner"] is JsonValue owner &&
        owner.TryGetValue<string>(out var name) &&
        (string.Equals(name, "RedGod69", StringComparison.OrdinalIgnoreCase) ||
         string.Equals(name, "minchillarmy", StringComparison.OrdinalIgnoreCase));

    internal static bool AcceptMetadata(bool hasPrompt, bool edited, bool allowModified) =>
        hasPrompt && (!edited || allowModified);
}
