import { createVNode, defineComponent, Fragment, h, isVNode, ref, type VNode, type VNodeChild, watch } from 'vue';
import { Table } from '@arco-design/web-vue';

import AssetColumnHeader from './AssetColumnHeader.vue';

import useAppStore from '@/store/modules/app';
import useUserStore from '@/store/modules/user';

/** Keeps the platform table and cell slots; only column headers and local width preferences are adapted. */
export default defineComponent({
  name: 'AssetTable',
  inheritAttrs: false,
  props: { tableKey: { type: String, required: true } },
  setup(props, { attrs, slots }) {
    const app = useAppStore();
    const user = useUserStore();
    const widths = ref<Record<string, number>>({});
    const preferenceKey = () =>
      `asset-column-widths:${encodeURIComponent(String(user.id))}:${encodeURIComponent(app.currentOrgId)}:${
        props.tableKey
      }`;
    watch(
      [() => props.tableKey, () => user.id, () => app.currentOrgId],
      () => {
        widths.value = {};
        if (typeof window === 'undefined') return;
        try {
          const saved = JSON.parse(localStorage.getItem(preferenceKey()) || '{}');
          if (saved && typeof saved === 'object' && !Array.isArray(saved)) {
            Object.entries(saved).forEach(([key, value]) => {
              if (typeof value === 'number' && Number.isFinite(value) && value >= 80 && value <= 1600)
                widths.value[key] = value;
            });
          }
        } catch {
          // Resizing remains available when browser preference storage is unavailable.
        }
      },
      { immediate: true }
    );
    function resize(key: string, value: number) {
      widths.value = { ...widths.value, [key]: Math.max(80, Math.min(1600, Math.round(value))) };
      if (typeof window === 'undefined') return;
      try {
        localStorage.setItem(preferenceKey(), JSON.stringify(widths.value));
      } catch {
        // A layout preference failure must not prevent using the table.
      }
    }
    return () => {
      let ordinal = 0;
      let totalWidth = 0;
      function columns(children: VNodeChild[]): VNodeChild[] {
        return children.map((child) => {
          if (!isVNode(child)) return child;
          if (child.type === Fragment && Array.isArray(child.children))
            return createVNode(Fragment, { key: child.key ?? undefined }, columns(child.children as VNodeChild[]));
          if (typeof child.type !== 'object' || !child.props?.title) return child;
          const column = child as VNode;
          const original = column.props || {};
          const key = String(original.dataIndex || original['data-index'] || column.key || `column-${ordinal++}`);
          const label = String(original.title);
          const initialWidth = Number.isFinite(Number(original.width)) ? Math.max(80, Number(original.width)) : 180;
          const width = widths.value[key] || initialWidth;
          totalWidth += width;
          const originalSlots =
            column.children && !Array.isArray(column.children) && typeof column.children === 'object'
              ? (column.children as Record<string, (...args: unknown[]) => VNodeChild[]>)
              : {};
          return createVNode(
            column.type,
            { ...original, key: column.key ?? undefined, dataIndex: key, width },
            {
              ...originalSlots,
              title: () =>
                h(
                  AssetColumnHeader,
                  { label, width, initialWidth, onResize: (value: number) => resize(key, value) },
                  {
                    default: originalSlots.title || (() => label),
                  }
                ),
            }
          );
        });
      }
      const prepared = columns(slots.columns?.() || []);
      const configuredScroll =
        typeof attrs.scroll === 'object' && attrs.scroll ? (attrs.scroll as Record<string, unknown>) : {};
      return h(
        Table,
        {
          ...attrs,
          class: ['asset-resizable-table', attrs.class],
          scroll: { ...configuredScroll, x: Math.max(Number(configuredScroll.x) || 0, totalWidth + 48) },
        },
        { ...slots, columns: () => prepared }
      );
    };
  },
});
