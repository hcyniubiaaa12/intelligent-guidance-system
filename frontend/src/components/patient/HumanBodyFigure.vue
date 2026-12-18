<template>
  <svg ref="figureEl" class="p-body" viewBox="0 0 200 420" role="group" :aria-label="`${faceName}人体图`">
    <defs>
      <linearGradient :id="`${uid}-porcelain`">
        <stop stop-color="#6da6bf" />
        <stop offset=".045" stop-color="#a3d2e4" />
        <stop offset=".17" stop-color="#d4edf7" />
        <stop offset=".43" stop-color="#b8deed" />
        <stop offset=".75" stop-color="#97c9dc" />
        <stop offset=".95" stop-color="#699db4" />
        <stop offset="1" stop-color="#9ed2e7" />
      </linearGradient>
      <linearGradient :id="`${uid}-glassLimb`">
        <stop stop-color="#75a9be" />
        <stop offset=".11" stop-color="#d0ebf6" />
        <stop offset=".25" stop-color="#d5eff9" />
        <stop offset=".57" stop-color="#a6d0e2" />
        <stop offset=".9" stop-color="#7aacbf" />
        <stop offset="1" stop-color="#608ea8" />
      </linearGradient>
      <linearGradient :id="`${uid}-glassArm`" x1="0" x2=".94" y1=".43" y2=".74">
        <stop stop-color="#7eb1c7" />
        <stop offset=".18" stop-color="#d1ecf9" />
        <stop offset=".32" stop-color="#e0f5ff" />
        <stop offset=".54" stop-color="#abd4e4" />
        <stop offset=".92" stop-color="#80b0c5" />
        <stop offset="1" stop-color="#628ea4" />
      </linearGradient>
      <linearGradient :id="`${uid}-glassCalf`" x1=".1" x2=".83" y1=".44" y2=".368">
        <stop stop-color="#85b6cc" />
        <stop offset=".3" stop-color="#daeff9" />
        <stop offset=".7" stop-color="#9bc6d8" />
        <stop offset="1" stop-color="#699bb3" />
      </linearGradient>
      <radialGradient :id="`${uid}-sphere`" cx=".32" cy=".26" r=".76">
        <stop stop-color="#f0fcff" />
        <stop offset=".54" stop-color="#b5dbea" />
        <stop offset=".88" stop-color="#78a8bf" />
        <stop offset="1" stop-color="#95c6d9" />
      </radialGradient>
      <linearGradient :id="`${uid}-wedge`" x1="0" x2=".18" y1="0" y2="1">
        <stop stop-color="#f1fbff" stop-opacity=".96" />
        <stop offset="1" stop-color="#badeec" stop-opacity="0" />
      </linearGradient>
      <linearGradient :id="`${uid}-shade`" x1="0" x2=".12" y1="0" y2="1">
        <stop stop-color="#527e98" stop-opacity=".63" />
        <stop offset="1" stop-color="#557c96" stop-opacity="0" />
      </linearGradient>

      <pattern :id="`${uid}-pat-dis`" width="7" height="7" patternUnits="userSpaceOnUse">
        <rect width="7" height="7" class="p-body__patternbase" />
        <path d="M-2 2L2 -2M0 7L7 0M5 9L9 5" class="p-body__patternline" />
      </pattern>

      <g :id="`${uid}-armSide`">
        <path
          d="M60 73Q47 74 43 91Q40 99 40 109C38 121 34 133 32 144C25 157 24 162 23 174Q20 196 15 211L10 221L5 230Q4 232 7 232L13 226L10 245Q10 249 13 247L16 236L15 250Q16 253 18 250L20 237L20 248Q22 251 23 247L24 236L25 242Q27 245 28 239L28 217C28 211 31 205 34 198Q46 174 47 157C48 150 56 140 59 128L67 98Q70 81 60 73Z"
          :fill="`url(#${uid}-glassArm)`"
        />
        <path d="M61 78Q46 81 44 107C52 101 59 99 61 78M45 111C39 120 39 135 35 142C43 147 50 122 51 110Z" :fill="`url(#${uid}-wedge)`" stroke="none" />
        <path d="M32 146Q45 149 43 159C38 178 34 191 25 199C30 181 39 157 32 146" :fill="`url(#${uid}-shade)`" stroke="none" opacity=".55" />
        <path d="M25 176Q28 149 35 153Q35 165 25 201" stroke="none" :fill="`url(#${uid}-wedge)`" opacity=".7" />
        <path d="M15 213Q20 218 27 216M33 146Q39 149 47 147" fill="none" stroke="#effbff" opacity=".68" />
      </g>

      <g :id="`${uid}-legSide`">
        <path
          d="M59 183C53 211 60 237 65 265Q67 277 65 294C63 300 57 319 60 335L66 376Q67 382 64 389Q64 394 58 398L54 406Q53 411 65 411L78 410C81 409 80 403 81 401Q85 398 81 389C81 385 80 380 80 373C80 359 89 333 87 317Q85 297 90 280Q96 261 98 224L100 211L100 190Z"
          :fill="`url(#${uid}-glassLimb)`"
        />
        <path d="M61 212C63 202 74 197 87 222Q99 241 89 276C84 284 76 276 72 256Z" :fill="`url(#${uid}-wedge)`" stroke="none" />
        <path d="M68 290Q76 282 88 287C85 302 86 308 87 315Q89 328 85 346Q81 366 79 381Q73 390 66 381C69 364 55 337 62 309Z" :fill="`url(#${uid}-glassCalf)`" opacity=".83" stroke="none" />
        <path d="M74 301Q62 319 68 354L74 379L77 309Z" stroke="none" :fill="`url(#${uid}-wedge)`" />
        <path d="M67 289Q78 278 87 285M66 383Q72 390 80 384" fill="none" stroke="#f1fbff" opacity=".62" />
        <path d="M63 402Q70 392 69 383Q78 386 78 395L75 404Z" stroke="none" :fill="`url(#${uid}-wedge)`" />
      </g>

      <g :id="`${uid}-chestSide`">
        <path d="M59 88Q64 77 83 82L98 86L97 111Q90 119 67 108Q59 107 59 88" :fill="`url(#${uid}-wedge)`" />
        <path d="M65 112Q81 121 98 113L96 137Q79 130 65 112M68 162Q76 184 92 200Q77 194 64 182Z" :fill="`url(#${uid}-shade)`" opacity=".55" />
        <path d="M64 85Q76 77 96 84M70 174L88 190" fill="none" stroke="#f3fdff" stroke-width="1.8" opacity=".64" />
        <path d="M80 58Q88 64 95 80Q86 72 80 58" fill="#739cb1" opacity=".62" />
        <path d="M75 125Q85 120 97 122L98 155L89 178L80 159Z" :fill="`url(#${uid}-wedge)`" opacity=".43" />
        <path d="M81 123Q87 110 97 127L97 141Q89 140 81 143ZM74 64L94 78L58 82Z" :fill="`url(#${uid}-wedge)`" opacity=".45" />
      </g>

      <g :id="`${uid}-backSide`">
        <path d="M58 83Q70 71 94 89L96 146Q78 141 66 112Z" :fill="`url(#${uid}-wedge)`" />
        <path d="M64 87L84 94Q80 114 70 120M67 147Q83 127 91 100L95 168L68 180Z" :fill="`url(#${uid}-shade)`" opacity=".57" />
        <path d="M69 82L92 91Q96 109 77 118M92 146L79 174" fill="none" stroke="#e8f6fc" stroke-width="1.5" />
        <path d="M61 181Q92 170 99 201Q97 222 63 214" :fill="`url(#${uid}-sphere)`" opacity=".56" />
        <path d="M67 286Q72 296 87 287L82 299Q75 300 67 286" :fill="`url(#${uid}-shade)`" opacity=".72" />
        <path d="M66 314Q68 299 83 308L80 348L74 362Z" :fill="`url(#${uid}-wedge)`" />
      </g>

      <g :id="`${uid}-faceSide`">
        <path d="M84 25Q89 20 98 26Q91 33 86 27Z" opacity=".56" :fill="`url(#${uid}-shade)`" />
        <path d="M85 23Q92 19 98 24M92 36L97 35" stroke="#ffffff" stroke-width="1.2" opacity=".75" fill="none" />
        <path d="M94 41Q89 40 86 30L96 31Z" :fill="`url(#${uid}-wedge)`" opacity=".53" />
      </g>

      <g :id="`${uid}-model`" stroke="#6494ad" stroke-width=".95" stroke-linejoin="round">
        <use :href="`#${uid}-legSide`" />
        <use :href="`#${uid}-legSide`" transform="translate(200 0) scale(-1 1)" />
        <use :href="`#${uid}-armSide`" />
        <use :href="`#${uid}-armSide`" transform="translate(200 0) scale(-1 1)" />
        <path
          d="M88 42C89 51 88 59 83 62L58 73C47 78 52 92 60 106C62 122 69 130 69 148Q69 159 61 177L58 191C72 195 82 202 93 211L100 215L107 211C118 202 128 195 142 191L139 177Q131 159 131 148C131 130 138 122 140 106C148 92 153 78 142 73L117 62C112 59 111 51 112 42Z"
          :fill="`url(#${uid}-porcelain)`"
        />
        <path d="M87 47Q101 65 113 47L111 63Q101 68 99 79L87 63Z" stroke="none" :fill="`url(#${uid}-shade)`" />
        <g v-if="face === 'front'" stroke="none">
          <use :href="`#${uid}-chestSide`" />
          <use :href="`#${uid}-chestSide`" transform="translate(200 0) scale(-1 1)" />
          <ellipse cx="100" cy="159" rx="1.6" ry="2.2" fill="#729bb1" />
          <path d="M100 85L100 153" stroke="#e7f5fb" opacity=".52" />
        </g>
        <g v-else stroke="none">
          <use :href="`#${uid}-backSide`" />
          <use :href="`#${uid}-backSide`" transform="translate(200 0) scale(-1 1)" />
          <path d="M100 52Q98 93 100 179" stroke="#608da5" stroke-width="5" opacity=".32" />
          <path d="M100 61V176" stroke="#e6f6ff" stroke-width="3.5" stroke-linecap="round" stroke-dasharray="2 5" />
        </g>
        <path
          d="M81 27C77 13 86 4 100 4S123 13 119 27Q125 23 119 36L116 38Q114 46 105 52Q100 55 95 52Q86 46 84 38L81 36Q75 23 81 27Z"
          :fill="`url(#${uid}-sphere)`"
        />
        <g v-if="face === 'front'" stroke="none">
          <use :href="`#${uid}-faceSide`" />
          <use :href="`#${uid}-faceSide`" transform="translate(200 0) scale(-1 1)" />
          <path d="M100 24L104 36L97 36L99 24" fill="#f3fdff" opacity=".75" />
          <path d="M95 41Q100 43 105 41" fill="none" stroke="#7c9eb0" stroke-width="1.1" />
        </g>
        <path v-else d="M82 31Q80 9 100 7Q124 8 118 34Q114 46 100 49Q87 47 82 31" stroke="none" :fill="`url(#${uid}-sphere)`" />
      </g>

      <filter :id="`${uid}-warm-sel`" color-interpolation-filters="sRGB">
        <feColorMatrix
          type="matrix"
          values="0.35 0.35 0.42 0 0.04 0.52 0.32 0.04 0 0.01 0.55 0.22 0.00 0 -0.03 0 0 0 1 0"
        />
      </filter>

      <clipPath v-if="litHoverAreas.length" :id="`${uid}-clip-hov`">
        <path v-for="area in litHoverAreas" :key="`h-${area.key}`" :d="area.path" />
      </clipPath>
      <clipPath v-if="solidSelectedAreas.length" :id="`${uid}-clip-sel`">
        <path v-for="area in solidSelectedAreas" :key="`s-${area.key}`" :d="area.path" />
      </clipPath>
    </defs>

    <!-- 脚下冰瓷底座光环 -->
    <g class="p-body__pedestal" aria-hidden="true">
      <ellipse cx="100" cy="409" rx="60" ry="7" fill="#8cb4c5" opacity=".23" />
      <ellipse cx="100" cy="408" rx="49" ry="5.8" stroke="#effdff" stroke-width="1.7" fill="none" />
    </g>

    <!-- 3D 磨砂冰瓷人体雕塑 + 冷暖对比热区光效 -->
    <g class="p-body__sculpture">
      <use :href="`#${uid}-model`" class="p-body__base" :class="{ 'is-dimmed': hasSelection }" pointer-events="none" />
      <use
        v-if="litHoverAreas.length"
        :href="`#${uid}-model`"
        :clip-path="`url(#${uid}-clip-hov)`"
        class="p-body__lit p-body__lit--hover"
        pointer-events="none"
      />
      <use
        v-if="solidSelectedAreas.length"
        :href="`#${uid}-model`"
        :clip-path="`url(#${uid}-clip-sel)`"
        :filter="`url(#${uid}-warm-sel)`"
        class="p-body__lit p-body__lit--selected"
        pointer-events="none"
      />
    </g>

    <!-- 停用斜纹遮罩 / 单侧虚线对侧标记 -->
    <g v-if="disabledAreas.length || softSelectedAreas.length" aria-hidden="true">
      <path
        v-for="area in disabledAreas"
        :key="`dis-${area.key}`"
        :d="area.path"
        :fill="`url(#${uid}-pat-dis)`"
        class="p-body__disabledfill"
      />
      <path
        v-for="area in softSelectedAreas"
        :key="`soft-${area.key}`"
        :d="area.path"
        class="p-body__soft"
      />
    </g>

    <!-- 无障碍 13 区域透明热区层：保留全部点击/键盘漫游/左右方位语义 -->
    <g class="p-body__pieces">
      <g
        v-for="area in areas"
        :key="area.key"
        :ref="(el) => setAreaRef(area.key, el)"
        class="p-body__area"
        :class="areaClasses(area)"
        :data-region="area.id"
        :data-part="area.part"
        :data-piece="area.key"
        role="button"
        :tabindex="enabled(area.id) && tabKey === area.key ? 0 : -1"
        :aria-label="`${faceName} ${area.label}`"
        :aria-pressed="selected(area.id)"
        :aria-disabled="!enabled(area.id)"
        @click="choose(area)"
        @keydown="onAreaKey($event, area)"
        @focus="onFocus($event, area)"
        @blur="focusedKey = null"
        @pointerenter="onPointerEnter($event, area)"
        @pointerleave="hoveredKey = null; touchedKey = null"
        @pointerdown="onPointerDown($event, area)"
        @pointerup="touchedKey = null"
        @pointercancel="touchedKey = null"
      >
        <path v-if="enabled(area.id)" class="p-body__hit" :d="area.path" />
      </g>
    </g>

    <g v-if="solidSelectedAreas.length" class="p-body__selrings" aria-hidden="true">
      <path v-for="area in solidSelectedAreas" :key="`sh-${area.key}`" :d="area.path" class="p-body__selring-halo" />
      <path v-for="area in solidSelectedAreas" :key="`se-${area.key}`" :d="area.path" class="p-body__selring-edge" />
    </g>

    <g v-if="litHoverAreas.length" class="p-body__hoverrings" aria-hidden="true">
      <path v-for="area in litHoverAreas" :key="`hr-${area.key}`" :d="area.path" class="p-body__hoverring" />
    </g>

    <g class="p-body__badges" aria-hidden="true">
      <g v-for="area in solidSelectedAreas" :key="`b-${area.key}`" :transform="`translate(${area.x} ${area.y})`">
        <circle r="10.2" class="p-body__badgehalo" />
        <circle r="7" class="p-body__badgebg" />
        <path d="M-2.9 0.1L-0.8 2.2L3.2 -2.3" class="p-body__badgecheck" />
      </g>
    </g>

    <!-- 描边最后绘制，避免相邻色块把当前编辑或键盘焦点盖住。 -->
    <g class="p-body__rings" aria-hidden="true">
      <path v-for="area in activeAreas" :key="`a-${area.key}`" :d="area.path" class="p-body__ring p-body__ring--active" />
      <path v-if="focusedArea" :d="focusedArea.path" class="p-body__ring p-body__ring--focus" />
    </g>

    <g v-if="showSides" class="p-body__sides" aria-hidden="true" :style="{ fontSize: `${12 * textScale}px` }">
      <text x="8" y="413">{{ face === 'front' ? '右' : '左' }}</text>
      <text x="192" y="413" text-anchor="end">{{ face === 'front' ? '左' : '右' }}</text>
    </g>
  </svg>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import { regionById } from '../../utils/bodyMap'

const props = defineProps({
  face: { type: String, default: 'front' },
  active: { type: String, default: null },
  selected: { type: Function, required: true },
  enabled: { type: Function, required: true },
  sideOf: { type: Function, default: () => '' },
  preview: { type: Function, default: () => false },
  showSides: { type: Boolean, default: true }
})
const emit = defineEmits(['select', 'point'])
const uid = `bf-${useId().replace(/[^a-zA-Z0-9_-]/g, '')}`
const figureEl = ref(null)
const areaRefs = new Map()
const hoveredKey = ref(null)
const focusedKey = ref(null)
const touchedKey = ref(null)
const rovingKey = ref(null)
const textScale = ref(1)
const faceName = computed(() => props.face === 'front' ? '正面' : '背面')

const CENTER = {
  head: 'M74 3 H126 V46 L118 47 C112 53 106 55 100 55 C94 55 88 53 82 47 L74 46 Z',
  neck: 'M82 47 C88 53 94 55 100 55 C106 55 112 53 118 47 L122 65 C115 70 107 73 100 73 C93 73 85 70 78 65 Z',
  hip: 'M61 182 C74 187 87 190 100 190 C113 190 126 187 139 182 L144 198 C130 205 116 212 104 217 L96 217 C84 212 70 205 56 198 Z'
}
const TRUNK = {
  front: {
    chest: 'M78 65 C85 70 93 73 100 73 C107 73 115 70 122 65 L122 73 C132 81 138 93 139 106 C138 117 134 124 132 132 C121 136 111 138 100 138 C89 138 79 136 68 132 C66 124 62 117 61 106 C62 93 68 81 78 73 Z',
    abd: 'M68 132 C79 136 89 138 100 138 C111 138 121 136 132 132 C130 142 131 154 137 171 L139 182 C126 187 113 190 100 190 C87 190 74 187 61 182 L63 171 C69 154 70 142 68 132 Z'
  },
  back: {
    // 腰部从肩胛下缘起，与正面腹部保留不同的分区高度。
    back: 'M78 65 C85 70 93 73 100 73 C107 73 115 70 122 65 L122 73 C132 81 138 93 139 106 C137 120 132 131 131 144 C121 147 111 149 100 149 C89 149 79 147 69 144 C68 131 63 120 61 106 C62 93 68 81 78 73 Z',
    waist: 'M69 144 C79 147 89 149 100 149 C111 149 121 147 131 144 C131 156 134 168 139 182 C126 187 113 190 100 190 C87 190 74 187 61 182 C66 168 69 156 69 144 Z'
  }
}
const PAIRED = {
  shoulder: {
    vl: 'M78 65 L54 71 C41 75 37 88 36 106 L61 106 C62 93 68 81 78 73 Z',
    vr: 'M122 65 L146 71 C159 75 163 88 164 106 L139 106 C138 93 132 81 122 73 Z'
  },
  arm: {
    vl: 'M36 106 L61 106 L59 128 C56 141 49 150 48 158 C46 175 35 198 30 214 L10 212 C16 195 18 174 20 162 C22 149 31 128 36 106 Z',
    vr: 'M164 106 L139 106 L141 128 C144 141 151 150 152 158 C154 175 165 198 170 214 L190 212 C184 195 182 174 180 162 C178 149 169 128 164 106 Z'
  },
  hand: {
    vl: 'M10 211 L31 214 L31 244 C29 253 21 256 14 255 C5 254 1 244 2 230 C4 222 7 216 10 211 Z',
    vr: 'M190 211 L169 214 L169 244 C171 253 179 256 186 255 C195 254 199 244 198 230 C196 222 193 216 190 211 Z'
  },
  thigh: {
    vl: 'M56 198 C70 205 84 212 96 217 L100 217 L98 232 C97 253 94 268 91 278 C83 281 73 281 65 278 C60 252 54 224 56 198 Z',
    vr: 'M144 198 C130 205 116 212 104 217 L100 217 L102 232 C103 253 106 268 109 278 C117 281 127 281 135 278 C140 252 146 224 144 198 Z'
  },
  knee: {
    vl: 'M65 278 C73 281 83 281 91 278 C89 287 87 296 88 304 C80 307 71 307 63 304 C64 295 66 286 65 278 Z',
    vr: 'M135 278 C127 281 117 281 109 278 C111 287 113 296 112 304 C120 307 129 307 137 304 C136 295 134 286 135 278 Z'
  },
  calf: {
    vl: 'M63 304 C71 307 80 307 88 304 C90 324 83 356 81 378 L81 383 C75 386 69 386 64 383 C64 373 59 348 58 331 C57 320 61 311 63 304 Z',
    vr: 'M137 304 C129 307 120 307 112 304 C110 324 117 356 119 378 L119 383 C125 386 131 386 136 383 C136 373 141 348 142 331 C143 320 139 311 137 304 Z'
  },
  foot: {
    vl: 'M64 383 C69 386 75 386 81 383 C84 391 85 402 80 411 L55 412 C51 410 53 402 58 397 C62 393 63 388 64 383 Z',
    vr: 'M136 383 C131 386 125 386 119 383 C116 391 115 402 120 411 L145 412 C149 410 147 402 142 397 C138 393 137 388 136 383 Z'
  }
}
const ANCHORS = {
  head: [100, 27], neck: [100, 61], hip: [100, 199],
  chest: [100, 104], abd: [100, 160], back: [100, 108], waist: [100, 166],
  shoulder: [[53, 88], [147, 88]], arm: [[36, 158], [164, 158]],
  hand: [[18, 234], [182, 234]], thigh: [[77, 244], [123, 244]],
  knee: [[76, 291], [124, 291]], calf: [[73, 342], [127, 342]],
  foot: [[70, 400], [130, 400]]
}

const shapeRegion = (shape) => (['thigh', 'calf'].includes(shape) ? 'leg' : shape)
const shapeName = (shape) => regionById(shapeRegion(shape))?.label || ''

function bodySide(face, part) {
  if (part === 'c') return null
  if (face === 'front') return part === 'vl' ? '右' : '左'
  return part === 'vl' ? '左' : '右'
}
const areas = computed(() => {
  const center = Object.entries({ ...CENTER, ...TRUNK[props.face] }).map(([id, path]) => ({
    key: `${id}:c`, shape: id, id, part: 'c', label: shapeName(id), path,
    x: ANCHORS[id][0], y: ANCHORS[id][1]
  }))
  const paired = Object.entries(PAIRED).flatMap(([shape, paths]) =>
    ['vl', 'vr'].map((part, i) => ({
      key: `${shape}:${part}`, shape, id: shapeRegion(shape),
      part, label: bodySide(props.face, part) + shapeName(shape), path: paths[part],
      x: ANCHORS[shape][i][0], y: ANCHORS[shape][i][1]
    }))
  )
  return [...center, ...paired].sort((a, b) => a.y - b.y || a.x - b.x)
})
const enabledAreas = computed(() => areas.value.filter((area) => props.enabled(area.id)))
const disabledAreas = computed(() => areas.value.filter((area) => !props.enabled(area.id)))
const tabKey = computed(() => enabledAreas.value.find((area) => area.key === rovingKey.value)?.key || enabledAreas.value[0]?.key)
const focusedArea = computed(() => areas.value.find((area) => area.key === focusedKey.value && props.enabled(area.id)))

function matchesSide(area) {
  const side = props.sideOf(area.id) || ''
  return area.part === 'c' || !['左', '右'].includes(side) || bodySide(props.face, area.part) === side
}
const solidSelectedAreas = computed(() => areas.value.filter((area) => props.selected(area.id) && matchesSide(area) && props.enabled(area.id)))
const hasSelection = computed(() => solidSelectedAreas.value.length > 0)
const softSelectedAreas = computed(() => areas.value.filter((area) => props.selected(area.id) && !matchesSide(area) && props.enabled(area.id)))
const activeAreas = computed(() => areas.value.filter((area) => area.id === props.active && matchesSide(area) && props.enabled(area.id)))
const litHoverAreas = computed(() =>
  areas.value.filter((area) =>
    !props.selected(area.id) &&
    props.enabled(area.id) &&
    (hoveredKey.value === area.key || touchedKey.value === area.key || props.preview(area.id))
  )
)

const pointed = computed(() => {
  const key = touchedKey.value || hoveredKey.value || focusedKey.value
  const area = areas.value.find((item) => item.key === key && props.enabled(item.id))
  return area ? area.label : null
})
watch(pointed, (label) => emit('point', label), { immediate: true })
function areaClasses(area) {
  return {
    'is-selected': props.selected(area.id) && matchesSide(area),
    'is-soft': props.selected(area.id) && !matchesSide(area),
    'is-active': props.active === area.id && matchesSide(area),
    'is-disabled': !props.enabled(area.id),
    'is-hovered': hoveredKey.value === area.key,
    'is-preview': props.preview(area.id) && !props.selected(area.id)
  }
}
function setAreaRef(key, el) {
  if (el) areaRefs.set(key, el)
  else areaRefs.delete(key)
}
function choose(area) {
  if (props.enabled(area.id)) emit('select', area.id, { part: area.part, side: bodySide(props.face, area.part) })
}
function onFocus(e, area) {
  focusedKey.value = e.currentTarget.matches(':focus-visible') ? area.key : null
  rovingKey.value = area.key
}
function onPointerEnter(e, area) {
  if (e.pointerType === 'mouse' && window.matchMedia('(hover: hover)').matches) hoveredKey.value = area.key
}
function onPointerDown(e, area) {
  if (e.pointerType !== 'mouse' && props.enabled(area.id)) touchedKey.value = area.key
}
function onAreaKey(e, area) {
  if (!props.enabled(area.id)) return
  focusedKey.value = area.key
  if (e.key === 'Enter' || e.key === ' ') {
    e.preventDefault()
    choose(area)
    return
  }
  if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return
  e.preventDefault()
  let target
  if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
    const list = enabledAreas.value
    const index = list.findIndex((item) => item.key === area.key)
    target = list[Math.max(0, Math.min(list.length - 1, index + (e.key === 'ArrowDown' ? 1 : -1)))]
  } else {
    const part = e.key === 'ArrowLeft' ? 'vl' : 'vr'
    target = enabledAreas.value.find((item) => item.shape === area.shape && item.part === part)
  }
  areaRefs.get(target?.key)?.focus()
}
let figureObserver = null
onMounted(() => {
  figureObserver = new ResizeObserver(() => {
    const rect = figureEl.value?.getBoundingClientRect()
    if (rect?.width && rect.height) textScale.value = 1 / Math.min(rect.width / 200, rect.height / 420)
  })
  figureObserver.observe(figureEl.value)
})
onBeforeUnmount(() => figureObserver?.disconnect())
</script>

<style scoped>
.p-body { display: block; width: 100%; height: 100%; min-height: 0; overflow: visible; }
.p-body__sculpture { filter: drop-shadow(var(--sh-body-drop)); }
.p-body__base { transition: opacity .2s var(--ease-out); }
.p-body__base.is-dimmed { opacity: .62; }
.p-body__lit { transition: opacity .18s var(--ease-out); }
.p-body__lit--hover { filter: saturate(1.5) brightness(1.04); opacity: .95; }
.p-body__lit--selected { opacity: .98; }
.p-body__disabledfill { opacity: .65; pointer-events: none; }
.p-body__soft { fill: var(--body-sel-soft); fill-opacity: .42; stroke: var(--body-sel); stroke-width: 1.5; stroke-dasharray: 4 3; pointer-events: none; }
.p-body__patternbase { fill: var(--body-skin); }
.p-body__patternline { fill: none; stroke: var(--line-2); stroke-width: 1.1; }
.p-body__area { cursor: pointer; outline: none !important; }
.p-body__area.is-disabled { cursor: default; }
.p-body__hit { fill: transparent; stroke: transparent; stroke-width: 8; pointer-events: all; }
.p-body__selrings, .p-body__hoverrings { pointer-events: none; }
.p-body__selring-halo { fill: none; stroke: var(--surface); stroke-width: 3.2; stroke-linejoin: round; opacity: .92; }
.p-body__selring-edge { fill: none; stroke: var(--body-sel-stroke); stroke-width: 1.75; stroke-linejoin: round; }
.p-body__hoverring { fill: none; stroke: var(--leaf); stroke-width: 1.4; stroke-linejoin: round; opacity: .75; }
.p-body__badges { pointer-events: none; filter: drop-shadow(var(--sh-rest)); }
.p-body__badgehalo { fill: var(--body-sel); opacity: .22; }
.p-body__badgebg { fill: var(--body-sel); stroke: var(--surface); stroke-width: 1.8; }
.p-body__badgecheck { fill: none; stroke: var(--on-accent); stroke-width: 1.9; stroke-linecap: round; stroke-linejoin: round; }
.p-body__rings { pointer-events: none; }
.p-body__ring { fill: none; stroke-width: 2.2; stroke-linejoin: round; transition: stroke .18s ease; }
.p-body__ring--active { stroke: var(--body-sel-deep); filter: drop-shadow(0 0 5px var(--body-sel-glow)); }
.p-body__ring--focus { stroke: var(--ink); }
.p-body__sides { fill: var(--ink-2); font-family: var(--sans); pointer-events: none; letter-spacing: 0; }
@media (prefers-reduced-motion: reduce) {
  .p-body__base,
  .p-body__lit { transition: none; animation: none !important; }
}
</style>
