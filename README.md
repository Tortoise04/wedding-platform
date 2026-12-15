# 缘集 · 婚礼策划一站式服务平台

> **一个单体应用，四端共用一套账号体系**：游客浏览门户、用户下单、商家履约、管理员治理。
> 后端 Spring Boot 3 + JPA + MySQL，前端 Vue 3 + Vite + Element Plus，**前后端同仓**，从需求到测试的全套工程文档一起放在 `docs/`。

`Java 17` · `Spring Boot 3.5.6` · `MySQL 8.0` · `Vue 3` · `Vite` · `Element Plus` · `JWT` · 25 张表 · 117 条接口 · 332 条验收用例

---

## 这个项目有什么不一样

市面上不缺"增删改查的商城 demo"。这个项目的区别在于三条**贯穿全栈的规则**，它们不是功能列表，是设计约束：

**1. 权限是四级的，而且是等级制不是互斥制**
`游客(0) → 登录(1) → 商家(2) → 管理员(3)`，由方法注解声明、拦截器执行。管理员天然能进商家接口——因为管理员要能代商家排查问题。同时商家店铺一被停用，旧 token 立刻失效（拦一次库），WebSocket 连接同步以 `4003` 关闭。

**2. 两条状态机，刻意解耦**
订单五态（待审核/已确认/履约中/已完成/已取消）与争议五态（待受理/举证中/仲裁中/已裁决/已关闭）互不占用。仲裁结果（退款/关单/处罚/驳回）作为独立动作落在订单与处罚表上，**不给订单状态机开分支**——这样两条状态机各自都只有 5 个状态，可枚举、可测试。

**3. 冲突交给数据库裁决，不交给应用层判断**
同一服务同一天同一时段只能有一条档期，靠 `UNIQUE KEY (service_id, schedule_date, slot)` 而不是"先查再插"。并发下"先查再插"必然双写，唯一键让数据库做最终裁决，冲突转成 400。

---

## 功能矩阵

| 端 | 能力 |
|---|---|
| **门户**（游客） | 服务多维度检索（关键词/分类/价格区间/商家/排序/分页）、服务详情与案例、商家主页、公告与资讯 |
| **用户端** | 下单与订单跟踪、收藏、浏览历史、在线咨询（WebSocket 实时）、评价（图文/视频/匿名）、发起争议并举证、资料与密码找回 |
| **商家端** | 入驻申请、服务发布与上下架、档期维护（按时段）、案例管理、订单履约、评价回复、咨询受理、店铺经营数据 |
| **管理端** | 平台看板、商家资质审核、服务审核、评价审核、订单监管、争议仲裁（受理/举证/裁决/处罚联动）、违规处罚（警告/下架/封禁，可解除）、公告资讯发布 |

---

## 架构一览

![系统总体架构图](docs/图/08_系统总体架构图.png)

四层：**表现层**（Vue 三端 + 门户）→ **接口层**（`JwtInterceptor` 鉴权 + `Result` 统一返回 + 全局异常）→ **业务层**（26 个 Service 实现，状态规则与事务边界都在这里）→ **数据层**（Spring Data JPA + MySQL 25 表）。

分层边界、一次请求的完整链路、五个关键机制的细节，见 **[docs/架构说明.md](docs/架构说明.md)**。

---

## 技术栈

| 层 | 技术 |
|---|---|
| 后端 | Spring Boot 3.5.6 · Spring Data JPA(Hibernate) · MySQL 8.0 · JWT(jjwt) · spring-security-crypto(仅 BCrypt) · WebSocket · Spring AI 1.0.3 |
| 前端 | Vue 3 · Vite · Vue Router · Element Plus · axios |
| 编译/运行 | Java 17 编译目标（本机 JDK 23 运行）· Node 24 · npm |
| 数据 | 25 张表 / 5 个域（账号与商家 · 服务与检索 · 交易与履约 · 互动与治理 · 智能助手） |

---

## 快速开始

### 1. 数据库

MySQL 8.0，库名 `wedding`。在**仓库根目录**依次执行四条（`schema.sql` 会先 DROP 同名表，**只在开发环境用**）：

```bash
mysql -u root -p --default-character-set=utf8mb4 -e "source sql/schema.sql"
mysql -u root -p --default-character-set=utf8mb4 -e "source sql/dev_seed.sql"
mysql -u root -p --default-character-set=utf8mb4 -e "source sql/dev_seed_extra.sql"
mysql -u root -p --default-character-set=utf8mb4 -e "source sql/dev_seed_more.sql"
```

- 第二条只建「3 个演示账号 + 6 个分类 + 1 个演示店铺」，**没有服务、订单、评价**；第三条补 5 家商家 / 12 个服务 / 4 笔订单；第四条补 4 家商家 / 18 个服务 / 14 笔订单 / 6 条评价 + 公告资讯。四条跑完是可浏览的演示主体（共 10 商家 / 30 服务 / 18 订单 / 6 评价），漏跑会看到一个空门户。
- `sql/migrate_*.sql` 是给**已经建过库的老环境**做增量用的，新建库不用跑；脚本内部有 `information_schema` 守卫，误跑也是空操作。

### 2. 配置（数据库口令与 JWT 密钥，不进仓库）

仓库里**没有任何真实凭据**。`application.yml` 只放占位与默认值，真实值走下面两种方式之一：

**方式 A · 环境变量**（优先级最高）

```powershell
$env:DB_URL      = "jdbc:mysql://localhost:3306/wedding?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "<你的 MySQL 口令>"
$env:JWT_SECRET  = "<至少 32 字节的随机串>"
```

**方式 B · 本地私有配置文件**

```powershell
copy src\main\resources\application-local.yml.example src\main\resources\application-local.yml
# 然后填入真实口令与密钥；该文件已被 .gitignore 排除
```

> `JWT_SECRET` 留空时每次启动随机生成一把：能跑，但**重启后所有 token 失效**，需重新登录。

### 3. 后端（端口 18888）

命令行需先指定 JDK 17+（默认 JDK 8 会报错）：

```powershell
$env:JAVA_HOME = "<你的 JDK 17+ 安装路径>"
mvn spring-boot:run
```

启动成功后访问 `http://localhost:18888`（推荐直接用 IDEA 运行）。

### 4. 前端（端口 5173）

```powershell
cd frontend
npm install
npm run dev
```

浏览器打开 `http://localhost:5173`。前端通过 Vite 代理把 `/api` 转发到后端 18888，无跨域问题。

---

## 演示账号（密码统一 `123456`）

| 账号 | 角色 | 登录后进入 |
|---|---|---|
| `admin` | 管理员 | 管理端（数据看板 / 审核 / 处罚 / 争议仲裁 / 公告资讯） |
| `merchant` | 商家 | 商家端（经营概览 / 服务管理 / 订单履约 / 评价回复 / 咨询 / 店铺资料） |
| `user` | 用户 | 用户端（订单 / 收藏 / 浏览 / 咨询 / 争议 / 资料） |

> 游客可直接浏览门户（服务检索 / 服务详情 / 商家 / 公告资讯），无需登录。

---

## 文档

四份正式文档随代码同仓维护，不是事后补的 README——**代码改了文档没改，按缺陷处理**。

| 文档 | 内容 |
|---|---|
| **[docs/架构说明.md](docs/架构说明.md)** | 分层、请求链路、25 表 5 域、两条状态机、五个关键机制 |
| [docs/01_需求分析说明书.md](docs/01_需求分析说明书.md) | 15 个功能模块 / 33 条用例 / 6 类非功能需求 / 5 张业务流程图 |
| [docs/02_系统总体设计说明书.md](docs/02_系统总体设计说明书.md) | **117 条接口全量清单** / 功能模块设计 / 关键技术设计 / 安全设计 |
| [docs/03_数据库设计说明书.md](docs/03_数据库设计说明书.md) | 25 张表的字段 / 索引 / 约束 + 4 张分域 ER 图 |
| [docs/04_测试用例与记录.md](docs/04_测试用例与记录.md) | **332 条用例全部通过** + 42 处历史缺陷记录（现象/根因/处理/证据）+ 2026-12-14 三端独立审查 37 处（见[整改台账](docs/审查缺陷汇总与整改台账-2026-12-15.md)） |
| [docs/AI工程化说明.md](docs/AI工程化说明.md) | 这套代码与文档是怎么在 AI 参与下被约束产出的 |

文档地图与阅读路径见 **[docs/README.md](docs/README.md)**。

---

## 仓库结构

```
wedding-platform/
├── src/main/java/com/wedding/     后端（约 218 个 .java）
│   ├── entity/          25 个实体，与 sql/schema.sql 的 25 张表一一对应
│   ├── enums/           订单 / 争议 / 审核 / 处罚 / 举证类型等状态枚举
│   ├── repository/      25 个数据访问接口（含聚合统计）
│   ├── spec/            ServiceSpecs：检索条件的可组合拼装
│   ├── service/ + impl/ 26 个业务实现，状态规则与事务边界
│   ├── controller/      33 个（Admin* 9 / Merchant* 7 / 其余 17）
│   ├── dto/             请求响应对象（实体不直接当响应体）
│   ├── annotation/      @RequireLogin / @RequireMerchant / @RequireAdmin
│   ├── interceptor/     JwtInterceptor：四级权限 + 商家停用即时失效
│   ├── common/          Result / PageResult 统一返回
│   ├── exception/       BusinessException + GlobalExceptionHandler
│   ├── config/          WebMvc / WebSocket / Password / 明文迁移
│   └── ws/              咨询消息推送
├── src/main/resources/application.yml
├── frontend/                      前端（Vue 3，31 个页面组件）
│   └── src/
│       ├── views/portal|user|merchant|admin/
│       ├── api/        http.js（注入 token / 解包 Result / 401 跳登录）+ chatSocket.js
│       ├── router/     index.js（meta.roles + beforeEach 守卫）
│       └── store/      登录态
├── sql/                           建表 + 种子 + 增量迁移 + 10 万行检索测试数据
├── docs/                          四份正式文档 + 架构说明 + AI工程化说明 + 三份独立审查报告 + 整改台账 + 16 张图
└── AGENTS.md                      AI 协作规则（改码前先出方案、三问、验收口径）
```

---

## 已知收尾项

1. JWT 无状态：已做「每请求回库核 `role` + 商家店铺状态」与「商家停用后登录被拒」两道闸（2026-12-12，改角色 / 停用后旧 token 下一次请求即 403），但**没有永久吊销**——解除停用后旧 token 复活；完整方案是 token 版本号或短期 token + 刷新令牌。普通用户封禁不在任务书范围内，未做。
2. 深分页（`offset` 很大）仍是线性扫描，10 万行量级下可感知，可改游标分页。
3. 无 JUnit 自动化测试，验收是外部接口级脚本（332 条），未随仓提供；后续把断言搬进 CI。

---

## 关于 AI 协作

这个项目的代码与文档有 AI 深度参与。约束方式是：**人定边界与完成标准，AI 执行与自检，编译/启动/接口实测做最终裁决**。规则写在 [`AGENTS.md`](AGENTS.md)，方法与本项目的具体事故教训（挪包不 clean 导致 Bean 冲突、实体直出泄露密码等）写在 [docs/AI工程化说明.md](docs/AI工程化说明.md)。
