// A5：埋点事件命名 域_动作，必须先在此白名单登记，未登记事件编译失败。
export const TRACK_EVENTS = [
  "health_probe",
  // add-account-profile A5（proposal 登记名，逐字）：
  "auth_register",
  "auth_login_success",
  "auth_login_fail",
  "auth_logout",
  "profile_save",
  // add-attraction-guides 3.4（spec A5 登记名，逐字）：
  "guide_view",
  "card_view",
  "guide_filter_search",
  // add-home-feed S6.3（spec A5 登记名，逐字）：
  "home_section_view",
  "home_cta_click",
  // add-ai-assistant 3.x（qa spec A5 登记名，逐字）：
  "ai_question_submit",
  "ai_answer_shown",
  "ai_citation_click",
  "ai_feedback_submit",
  "ai_image_upload",
  // upgrade-ai-chat-window 1.4（qa R9 S9.2：仅用户主动停止时发，断流不发）：
  "ai_answer_stop",
  // add-posts-frontend（A5 命名法 域_动作）：
  "article_publish",
  // add-ai-writing-and-attraction-tools 7.6（proposal 登记名逐字，与 post_* 同律：只在服务端确认后触发）：
  "article_ai_title_request",
  "article_ai_suggest_apply",
  // add-community-placeholder（community spec R2，proposal 登记名逐字）：
  "community_waitlist_join",
  // add-post-engagement-ui（community spec R11 / design D10，全部只在服务端确认后触发）：
  "post_vote",
  "post_favorite",
  "comment_post",
  "comment_reply",
  "comment_delete",
  // add-todo-list 4.3（proposal 登记名逐字，与参与面同律：只在服务端确认后触发）：
  "todo_create",
  "todo_toggle",
  "todo_delete",
  // connect-spots-to-backend 5.1（景点参与面，与 post_* 同律：只在后端确认后触发）：
  "spot_favorite",
  "spot_comment_post",
  "spot_comment_reply",
  "spot_comment_delete",
] as const;
export type TrackEvent = (typeof TRACK_EVENTS)[number];

// 骨架实现：仅 console 输出；接入真实分析端点由后续 change 替换本函数体。
export function track(event: TrackEvent, props?: Record<string, string | number | boolean>): void {
  console.debug("[track]", event, props ?? {});
}
