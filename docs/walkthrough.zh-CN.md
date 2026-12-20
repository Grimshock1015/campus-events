# Gather 校园活动报名与候补系统

## 启动和停止

打开 Docker Desktop，等 Docker 引擎启动。在 Windows 上解压整个项目，双击 **Start.cmd**。首次启动需要下载依赖，完成后会自动打开 [活动页面](http://127.0.0.1:8080/)。点击右上角的「中文」可切换语言。

其他系统可以在项目目录中运行 `docker compose up --build -d --wait`。停止时双击 **Stop.cmd** 或运行 `docker compose stop`。PostgreSQL 使用持久化数据卷，重启后保留报名结果。

这是本机课堂演示。右上角可切换五位示例学生，每位学生都能创建活动。真实校园环境需要接入学校的身份认证和权限管理。候补转正会写入待发通知表，程序不会发送邮件。

## 两分钟课堂演示

1. 打开 [GET /events?page=0&size=10](http://127.0.0.1:8080/events?page=0&size=10)。首次启动时能看到 6 个已发布的活动。编号 41 是草稿，列表从 42 开始。
2. 打开 [GET /events/42](http://127.0.0.1:8080/events/42)。查看 `capacity`、`confirmedCount`、`confirmed` 和 `waitlist`。Amy 和 Ben 占满两个名额，Chris 和 Dana 依次候补。
3. 返回活动页面，以 Amy 的身份取消报名。Chris 自动转正，Dana 成为候补第一名，正式人数仍是 2。
4. Amy 重新加入候补。切换到 Dana，再退出并重新加入。此时 Amy 排第一，Dana 排第二。新的排队号只在重新入队时分配。
5. 第一次启动时系统会设置示例活动的日期。若报名已截止，或要从头演示，创建一场容量为 2、截止时间在未来的新活动，然后依次切换 Amy、Ben、Chris、Dana 报名。

## 代码讲解

| 老师可能问的问题 | 代码在哪里 | 如何解释 |
| --- | --- | --- |
| 谁处理活动列表？ | [EventController.list](../src/main/java/com/campus/events/EventController.java) | Spring 把 GET 请求映射到方法，校验页码和每页数量。 |
| 如何筛选和分页？ | [EventService.list](../src/main/java/com/campus/events/EventService.java) | 只查 PUBLISHED，按 id 排序，用 LIMIT 和 OFFSET 分页。 |
| 如何判断哪位学生报名？ | [SessionController](../src/main/java/com/campus/events/SessionController.java) | 选择演示学生后，服务端保存登录身份。报名与取消都从当前会话读取学生 ID。 |
| 如何避免重复报名和超额报名？ | [表结构](../src/main/resources/db/migration/V1__campus_schema.sql) 和 [RegistrationService.register](../src/main/java/com/campus/events/RegistrationService.java) | 联合主键保证同一人同一场活动只有一行。每次修改前锁定活动行，依次判断余位和队列。 |
| 候补号码和当前位置有何区别？ | [RegistrationService.find](../src/main/java/com/campus/events/RegistrationService.java) | queueSeq 记录入队顺序。position 只统计当前仍排在自己之前的人，再加 1。 |
| 有人取消后怎么办？ | [RegistrationService.cancel](../src/main/java/com/campus/events/RegistrationService.java) | 正式学生退出且报名仍开放时，取队首转正。超过截止时间后仍可取消，但不再转正。计数、名单和待发通知在同一事务中提交或回滚。 |

## 运行测试

保持 Docker 引擎运行，并安装 JDK 17 或兼容版本。在项目目录打开 PowerShell。

```powershell
.\mvnw.cmd test
```

macOS 或 Linux 上使用 `sh mvnw test`。测试通过 Testcontainers 创建独立的 PostgreSQL 实例，不会清空演示数据库。

- [并发测试](../src/test/java/com/campus/events/CampusEventsIntegrationTest.java) 每轮让 50 名不同学生同时争抢 1 个名额，重置后共执行 20 轮。每轮都检查 50 名不同学生、1 名正式、49 名候补和活动人数。
- 回滚测试故意让数据库在转正时抛出异常。日志中的 `intentional promotion failure` 是测试的一部分，最后应看到 `BUILD SUCCESS`。
- [重启测试](../src/test/java/com/campus/events/RestartIntegrationTest.java) 在同一个测试数据库上先后启动两次应用，验证新建的活动和转正结果都能保留。

## 查询实际名单

在项目目录运行以下命令进入演示数据库。

```sh
docker compose exec db psql -U campus -d campus
```

```sql
SELECT u.name, r.status, r.queue_seq, e.confirmed_count, e.capacity
FROM registrations r
JOIN users u ON u.id = r.user_id
JOIN events e ON e.id = r.event_id
WHERE e.id = 42
ORDER BY r.status, r.queue_seq, u.id;
```

输入 `\q` 退出。更多接口和命令见 [README](../README.md)。
