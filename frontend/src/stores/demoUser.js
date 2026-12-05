import { reactive } from 'vue'

/**
 * 当前的演示身份（请求头 X-Demo-User），问答页与审批中心共用。仅用于演示，不是真实的身份认证。
 * v1.7：问答页按这个身份发起提问，决定模型发起的工具调用有什么权限；默认普通员工。
 * 放在模块级：跳到审计详情再返回时保持不变。
 */
export const DEMO_USERS = ['user', 'manager', 'admin']

export const demoUser = reactive({
  current: 'user'
})
