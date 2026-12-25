# LuminaLearn 模型系统提示词

完整系统提示词定义在 `core-genui/src/main/java/com/genui/learn/core/genui/GenUiSystemPrompt.kt`，运行时通过 `GenUiSystemPrompt.build(userCustomPrompt)` 拼接。

用户自定义附加提示词会被隔离在 `<user_preferences>` 区块中，并明示不得覆盖 GenUI 协议格式与安全边界。
