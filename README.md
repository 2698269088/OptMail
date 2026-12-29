# OptMail

支持物品附件与离线邮件的轻量级 Minecraft 邮件插件，同时内置玩家离线留言功能。基于 Paper API 开发，兼容 **Folia**。

- **作者**：MCOCET
- **主页**：https://home.mcocet.top
- **许可证**：[MIT](LICENSE)

## 功能特性

- **图形化邮箱**：收件箱分页浏览、邮件详情查看、可视化写信界面，操作直观。
- **物品附件**：写信界面支持放入多组物品作为附件（格数可配置），收信人可单封领取或一键全部领取，背包已满时安全拦截。
- **离线邮件**：支持给离线玩家发送邮件；含未领取附件的邮件永远不会被自动清理，防止物品丢失。
- **自动清理与容量限制**：可配置每人收件箱上限、邮件字数上限、发送冷却，以及已读无附件邮件的过期自动清理。
- **上线提醒与提示音**：玩家进服时提醒未读邮件和未领取附件，收到新邮件时可播放提示音。
- **离线留言（Note）**：支持给离线玩家发送**聊天留言**或**屏幕留言**（Title 大标题 / ActionBar 提示栏），对方上线后按设定的延迟与间隔依次展示；支持字数、条数、冷却、仅离线、禁止自留言、颜色代码等精细管控。
- **管理员代发与广播**：支持给指定玩家、全部已知玩家或当前在线玩家发送系统邮件，查看/清空他人邮箱、按 ID 删除邮件、代发留言等。
- **Folia 兼容**：自动检测运行环境，适配 Folia 区域化调度与标准 Paper 调度。
- **高度可配置**：`config.yml` 与 `messages.yml` 分离，支持 `&` 颜色代码与占位符，支持热重载。
- **轻量 JSON 存储**：无需外部数据库，主索引与玩家数据分文件存储并采用原子写入，安全可靠。

## 环境要求

- **服务端**：Paper 或其分支（兼容 Folia），Minecraft `1.20+`（`api-version: 1.20`）
- **Java**：JDK 17 及以上

## 安装与使用

1. 从 [Releases](https://github.com/2698269088/OptMail/releases) 下载构建好的插件，或自行从源码构建（见下文）。
2. 将 `OptMail-1.0.jar` 放入服务器的 `plugins/` 目录。
3. 启动服务器，插件会自动生成 `plugins/OptMail/` 配置目录。
4. 按需修改 `config.yml` 和 `messages.yml`，然后执行 `/optmail reload` 热重载配置。

## 命令

### 玩家命令（`/omail`，别名 `/om`）

| 命令 | 说明 |
| --- | --- |
| `/omail` 或 `/omail inbox [页码]` | 打开邮箱收件箱界面 |
| `/omail send <玩家> <内容>` | 发送纯文本邮件给指定玩家（支持离线玩家） |
| `/omail compose [玩家]` | 打开写信界面，可放入物品附件（别名 `write`） |
| `/omail read <邮件ID>` | 阅读指定邮件（含附件时提供可点击的领取提示） |
| `/omail claim <邮件ID\|all>` | 领取指定邮件附件，或使用 `all` 一键领取全部附件 |
| `/omail delete <邮件ID>` | 删除指定邮件（未领取附件的邮件不可删除） |
| `/omail clear` | 清空收件箱中已读且无未领取附件的邮件 |
| `/omail cancel` | 取消当前正在进行的写信会话 |
| `/omail note chat <玩家> <内容>` | 发送聊天留言（别名 `c`） |
| `/omail note screen <玩家> <内容>` | 发送屏幕留言（别名 `s`） |
| `/omail note <玩家> <内容>` | 快捷发送聊天留言 |
| `/omail note list` | 查看自己未展示的留言列表（别名 `l`） |
| `/omail note clear` | 清除自己未展示的留言 |
| `/omail help` | 查看玩家帮助信息 |

### 管理员命令（`/optmail`）

| 命令 | 说明 |
| --- | --- |
| `/optmail reload` | 重载配置文件与语言文件 |
| `/optmail send <玩家> <内容>` | 以系统邮局名义给指定玩家发送邮件 |
| `/optmail sendall <内容>` | 给所有已知玩家（含离线）发送系统邮件 |
| `/optmail sendonline <内容>` | 给当前所有在线玩家发送系统邮件 |
| `/optmail compose [玩家]` | 打开写信界面代发带附件的邮件（不受普通玩家限制） |
| `/optmail view <玩家> [页码]` | 查看指定玩家的邮箱 |
| `/optmail delete <邮件ID>` | 从数据库中全局删除指定 ID 的邮件 |
| `/optmail clear <玩家>` | 清空指定玩家的邮箱 |
| `/optmail note chat <玩家> <内容>` | 以系统邮局名义发送聊天留言（别名 `c`） |
| `/optmail note screen <玩家> <内容>` | 以系统邮局名义发送屏幕留言（别名 `s`） |
| `/optmail note <玩家> <内容>` | 快捷发送聊天留言 |
| `/optmail note view <玩家>` | 查看指定玩家未展示的留言列表（别名 `list`） |
| `/optmail note clear <玩家>` | 清除指定玩家未展示的留言 |
| `/optmail help` | 查看管理员帮助信息 |

> 拥有 `optmail.admin` 权限的玩家使用 `/omail` 时无视发信冷却；发送留言时豁免冷却、留言字数上限、仅离线与禁止自留言限制（通过 `/optmail note` 发送时以“系统邮局”名义发出）。

## 权限

| 权限节点 | 说明 | 默认 |
| --- | --- | --- |
| `optmail.use` | 使用 `/omail` 查看和管理自己的邮件 | `true`（所有人） |
| `optmail.note.use` | 使用 `/omail note` 给离线玩家发送聊天或屏幕留言 | `true`（所有人） |
| `optmail.send` | 使用 `/omail` 发送纯文本邮件 | `true`（所有人） |
| `optmail.send.attach` | 发送带有物品附件的邮件 | `true`（所有人） |
| `optmail.admin` | 使用 `/optmail` 管理员命令，并豁免普通玩家的发送限制 | `op`（仅 OP） |

## 配置文件说明

插件数据目录：`plugins/OptMail/`

- `config.yml`：核心功能开关与参数配置，主要分为三部分：
  - `settings`：收件箱上限（默认 200）、正文最大长度（默认 500）、发送冷却（默认 5 秒）、过期清理天数（默认 30 天，`0` 为关闭）、清理间隔、系统发件人名称、上线提醒、提示音等。
  - `gui`：收件箱、详情、写信界面标题，以及写信界面第一排可放置附件的格数（`compose-slots`，1~9）。
  - `note`：留言功能开关、仅离线限制、聊天/屏幕留言字数上限（默认 50 / 10）、每人留言容量、冷却、防自留言、展示延迟与间隔、屏幕留言模式（`TITLE` / `ACTION_BAR`）、颜色代码开关、留言有效期与提示音等。
- `messages.yml`：所有玩家可见提示文本，支持 `&` 颜色代码与对应占位符（如 `%player%`、`%id%`、`%count%` 等）。
- `database.json`：主数据库，保存全局邮件 ID 计数与玩家核心数据索引。
- `data/<玩家UUID>.json`：按玩家 UUID 分开存储的邮件与留言数据，写入时采用原子替换避免损坏。

## 从源码构建

使用 Maven 构建（已配置 `maven-shade-plugin`）：

```bash
git clone https://github.com/2698269088/OptMail.git
cd OptMail
mvn clean package
```

构建完成后，插件 JAR 文件位于 `target/` 目录下（选择不含 `original-` 前缀的 Shade 后产物）。

## 许可证

本项目基于 [MIT License](LICENSE) 开源。
