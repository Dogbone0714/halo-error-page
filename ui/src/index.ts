import type { PluginTab } from "@halo-dev/console-shared";
import { markRaw } from "vue";
import PreviewTab from "./views/PreviewTab.vue";

// definePlugin 只是回傳原物件，這裡直接匯出以避免把 console-shared 打包進來
export default {
  components: {},
  routes: [],
  extensionPoints: {
    "plugin:self:tabs:create": (): PluginTab[] => [
      {
        id: "error-page-preview",
        label: "預覽",
        component: markRaw(PreviewTab),
        permissions: ["system:plugins:manage"],
      },
    ],
  },
};
