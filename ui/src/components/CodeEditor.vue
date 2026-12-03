<script lang="ts" setup>
import { indentWithTab } from "@codemirror/commands";
import { html } from "@codemirror/lang-html";
import { EditorState } from "@codemirror/state";
import {
  Decoration,
  type DecorationSet,
  EditorView,
  MatchDecorator,
  ViewPlugin,
  type ViewUpdate,
  keymap,
} from "@codemirror/view";
import { basicSetup } from "codemirror";
import { onBeforeUnmount, onMounted, ref, watch } from "vue";

const props = withDefaults(defineProps<{ modelValue: string; placeholder?: string }>(), {
  placeholder: "",
});
const emit = defineEmits<{ (e: "update:modelValue", value: string): void }>();

const container = ref<HTMLDivElement>();
let view: EditorView | undefined;

// 以不同顏色標示 {{變數}}
const variableMatcher = new MatchDecorator({
  regexp: /\{\{\s*[a-zA-Z]+\s*\}\}/g,
  decoration: Decoration.mark({ class: "cm-ep-var" }),
});

const variableHighlighter = ViewPlugin.fromClass(
  class {
    decorations: DecorationSet;
    constructor(v: EditorView) {
      this.decorations = variableMatcher.createDeco(v);
    }
    update(update: ViewUpdate) {
      this.decorations = variableMatcher.updateDeco(update, this.decorations);
    }
  },
  { decorations: (instance) => instance.decorations },
);

const theme = EditorView.theme({
  "&": {
    height: "100%",
    fontSize: "13px",
    border: "1px solid #d1d5db",
    borderRadius: "6px",
    backgroundColor: "#fff",
  },
  "&.cm-focused": { outline: "2px solid #4f46e5", outlineOffset: "-1px" },
  ".cm-scroller": {
    fontFamily: "ui-monospace, SFMono-Regular, Menlo, Consolas, monospace",
    lineHeight: "1.6",
  },
  ".cm-gutters": {
    backgroundColor: "#f9fafb",
    color: "#9ca3af",
    borderRight: "1px solid #e5e7eb",
    borderTopLeftRadius: "6px",
    borderBottomLeftRadius: "6px",
  },
  ".cm-ep-var": {
    color: "#b45309",
    backgroundColor: "#fef3c7",
    borderRadius: "3px",
    fontWeight: "600",
  },
});

onMounted(() => {
  view = new EditorView({
    parent: container.value!,
    state: EditorState.create({
      doc: props.modelValue,
      extensions: [
        basicSetup,
        keymap.of([indentWithTab]),
        html({ autoCloseTags: true, matchClosingTags: true }),
        EditorState.tabSize.of(2),
        EditorView.lineWrapping,
        variableHighlighter,
        theme,
        EditorView.updateListener.of((update) => {
          if (update.docChanged) emit("update:modelValue", update.state.doc.toString());
        }),
      ],
    }),
  });
});

// 外部替換內容（例如切換規則、載入內建模板）時同步到編輯器
watch(
  () => props.modelValue,
  (value) => {
    if (!view || value === view.state.doc.toString()) return;
    view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: value } });
  },
);

onBeforeUnmount(() => view?.destroy());

/** 在游標位置插入文字。 */
function insert(text: string) {
  if (!view) return;
  view.dispatch(view.state.replaceSelection(text));
  view.focus();
}

defineExpose({ insert });
</script>

<template>
  <div ref="container" class="ep-code-editor" />
</template>

<style scoped>
.ep-code-editor {
  height: 480px;
  resize: vertical;
  overflow: hidden;
  min-height: 240px;
}
</style>
