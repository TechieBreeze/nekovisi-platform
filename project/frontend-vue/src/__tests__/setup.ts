// 测试环境 setup：jsdom/happy-dom 不能完整模拟 reka-ui 的 Teleport + PointerEvent。
// Select 组件在真实浏览器下使用 popover 浮层；测试中需要 select 交互的 case 改用 E2E 覆盖。
// 此文件保留以便未来接入 @vue/test-utils 全局组件机制时扩展。
