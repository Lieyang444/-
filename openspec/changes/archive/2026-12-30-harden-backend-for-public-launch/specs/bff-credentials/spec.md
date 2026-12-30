# Delta: bff-credentials

## MODIFIED Requirements

### Requirement: 后端 x-bff-client 校验开关
`app.require-bff-client`（env `REQUIRE_BFF_CLIENT`，基线默认 false；`application-prod.yml` 置 true——
生产形态默认开启）开启后，`/api/v1/**` 的 POST/PUT/PATCH/DELETE SHALL 要求 `x-bff-client: 1`，缺失返回 403 `BFF_CLIENT_REQUIRED`；安全方法不受影响；Cookie 拒收规则优先于写门。

#### Scenario: 开关开启后的裸写
- **WHEN** REQUIRE_BFF_CLIENT=true 且 POST /api/v1/** 无 x-bff-client 头
- **THEN** 403 BFF_CLIENT_REQUIRED

#### Scenario: BFF 流量不受开关影响
- **WHEN** 开关开启且写请求经 BFF 转发
- **THEN** 请求携带 x-bff-client: 1 过门，落入正常认证判定

#### Scenario: prod 形态默认开启
- **WHEN** 以 `prod` profile 启动且未显式设置 `REQUIRE_BFF_CLIENT`
- **THEN** 写门生效（裸写 403）——生产护栏不依赖"别忘了设环境变量"
