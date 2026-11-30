package fr.naibridge.app;

public class PostPolicyTest {
    private static void check(boolean result) {
        if (!result) throw new AssertionError();
    }
    public static void main(String[] args) {
        check(PostPolicy.allowModified("RedGod69"));
        check(PostPolicy.allowModified("redgod69"));
        check(PostPolicy.allowModified("minchillarmy"));
        check(PostPolicy.allowModified("MinChillArmy"));
        check(!PostPolicy.allowModified("RedGod690"));
        check(!PostPolicy.allowModified("minchillarmy2"));
        check(!PostPolicy.allowModified("other"));
        check(!PostPolicy.allowModified(null));
        check(PostPolicy.acceptMetadata(true,true,true));
        check(!PostPolicy.acceptMetadata(true,true,false));
        check(!PostPolicy.acceptMetadata(false,false,true));
        check(PostPolicy.acceptMetadata(true,false,false));
        check(PostPolicy.searchTags("redgod69","").equals("user:RedGod69 -loli -shota -young -child"));
        check(PostPolicy.searchTags("minchillarmy","").equals("user:minchillarmy -loli -shota -young -child"));
        check(PostPolicy.searchTags("novelai"," 3d").equals("novelai 3d -loli -shota -young -child"));
        System.out.println("PASS : 15 tests exception et recherche RedGod69/minchillarmy.");
    }
}
