import { describe, expect, it } from "vitest";
import {
  BFF_PATHS, INTEREST_TAGS, NOTIFICATION_TYPES, codePointLength, fieldErrorCopyKey,
  isValidAvatarUrl, isValidBio, isValidDmBody, isValidNickname, notificationHref,
  notificationLabel, previewOf, publicProfileFieldErrors, avatarInitial,
} from "../src/lib/userModule";

describe("userModule pure helpers (add-user-module R1–R4)", () => {
  it("exposes the fixed interest catalog and 8 notification types", () => {
    expect(INTEREST_TAGS).toHaveLength(10);
    expect(NOTIFICATION_TYPES).toHaveLength(8);
    expect(new Set(NOTIFICATION_TYPES).size).toBe(8);
  });

  it("validates profile fields by Unicode code points", () => {
    expect(isValidNickname("  阿岚  ")).toBe(true);
    expect(isValidNickname("   ")).toBe(false);
    expect(isValidNickname("😀".repeat(40))).toBe(true);
    expect(isValidNickname("😀".repeat(41))).toBe(false);
    expect(isValidBio("x".repeat(300))).toBe(true);
    expect(isValidBio("x".repeat(301))).toBe(false);
    expect(isValidAvatarUrl("https://cdn.test/a.png")).toBe(true);
    expect(isValidAvatarUrl("http://cdn.test/a.png")).toBe(false);
    expect(isValidAvatarUrl("")).toBe(true);
    expect(isValidDmBody("你好")).toBe(true);
    expect(isValidDmBody("  ")).toBe(false);
    expect(codePointLength("😀")).toBe(1);
  });

  it("truncates previews by code point and maps localized labels", () => {
    expect(codePointLength(previewOf("😀".repeat(250)))).toBe(200);
    expect(previewOf("short")).toBe("short");
    expect(notificationLabel("POST_VOTE", "en")).toBe("liked your post");
    expect(notificationLabel("POST_VOTE", "zh")).toBe("赞了你的帖子");
    expect(notificationHref({ targetType: "post", targetId: "abc" } as never)).toBe("/posts/abc");
    expect(notificationHref({ targetType: "article", targetId: "xyz" } as never)).toBe("/articles");
    expect(notificationHref({ targetType: "attraction", targetId: "s" } as never)).toBe("/spots");
    expect(avatarInitial(null)).toBe("?");
    expect(avatarInitial("  阿岚")).toBe("阿");
  });

  it("keeps BFF paths 1:1 with backend routes", () => {
    expect(BFF_PATHS.profile).toBe("/users/me/profile");
    expect(BFF_PATHS.notificationRead("n1")).toBe("/notifications/n1/read");
    expect(BFF_PATHS.conversationMessages("c/1")).toBe("/dm/conversations/c%2F1/messages");
    expect(BFF_PATHS.conversationRead("c1")).toBe("/dm/conversations/c1/read");
  });
});

describe("profile form validation helpers (polish-profile-page-ux)", () => {
  const clean = { nickname: "阿岚", avatarUrl: "https://cdn.test/a.png", bio: "爱逛博物馆", interestTags: ["museums"] };

  it("marks each failing public-profile field with its own copy key", () => {
    expect(publicProfileFieldErrors(clean)).toEqual({});
    // 空昵称是"必填"、超长/坏值是"检查该字段"：两种事实不能混成一句
    expect(publicProfileFieldErrors({
      nickname: "   ", avatarUrl: "http://cdn.test/a.png", bio: "x".repeat(301), interestTags: [],
    })).toEqual({
      nickname: "form.err.required",
      avatarUrl: "form.err.field",
      bio: "form.err.field",
    });
    expect(publicProfileFieldErrors({ ...clean, nickname: "😀".repeat(41) })).toEqual({ nickname: "form.err.field" });
    expect(publicProfileFieldErrors({ ...clean, avatarUrl: "https://cdn.test/" + "a".repeat(500) }))
      .toEqual({ avatarUrl: "form.err.field" });
  });

  it("accepts the whole tag catalog and flags only an over-cap list", () => {
    expect(publicProfileFieldErrors({ ...clean, interestTags: [...INTEREST_TAGS] })).toEqual({});
    expect(publicProfileFieldErrors({ ...clean, interestTags: [...INTEREST_TAGS, "extra"] }))
      .toEqual({ interestTags: "form.err.field" });
  });

  it("maps backend field error codes to keys without parsing messages", () => {
    expect(fieldErrorCopyKey("CITY_UNKNOWN")).toBe("form.err.CITY_UNKNOWN");
    expect(fieldErrorCopyKey("TAG_UNKNOWN")).toBe("form.err.field");
    expect(fieldErrorCopyKey(undefined)).toBe("form.err.field");
  });
});
