<script setup>
import { Icon } from '../../components/patient/visit/Icon'
import { useVisit } from '../../components/patient/visit/portal'
import { computed, ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { searchLocations, wings, addressOf, indexDepts } from '../../utils/visitIndex'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
const { rows, state, load, locate, book, openTour } = useVisit()
const router = useRouter()
const route = useRoute()
const user = useUserStore()
const query = ref('')
const options = [['all', '全部'], ...wings]
const tab = computed(() =>
  options.some(([id]) => id === route.query.building) ? route.query.building : 'all'
)
const items = computed(() => searchLocations(rows.value, query.value, tab.value))
function setWing(wing) {
  router.replace({ path: '/departments', query: wing === 'all' ? {} : { building: wing } })
}
function canConsult(item) {
  return (
    !item.preview ||
    (user.isGuest && [item.name, ...(item.aliases || [])].some((name) => indexDepts.includes(name)))
  )
}
function reset() {
  query.value = ''
  setWing('all')
}
onMounted(load)
</script>
<template>
  <section class="paper locations">
    <div class="wrap">
      <div class="crumb"><RouterLink to="/">首页</RouterLink><i>/</i>科室导航</div>
      <div class="index-heading">
        <TitleReveal :rows="['科室导航']" />
        <button class="line-link" @click="openTour">
          查看 3D 全景 <Icon name="ArrowUpRight" size="18" />
        </button>
      </div>
      <div class="controls">
        <label>
          <Icon name="Search" size="23" />
          <input
            type="search"
            aria-label="搜索科室或位置"
            autocomplete="off"
            v-model="query"
            maxlength="55"
            placeholder="搜索科室、楼栋或楼层"
          />
        </label>
        <div class="wings" role="group" aria-label="选择楼栋">
          <button v-for="[id, name] of options" :key="id" :aria-pressed="tab === id" @click="setWing(id)">
            {{ name }}
          </button>
        </div>
      </div>

      <p class="fine" role="status">
        <template v-if="state.loading">正在更新科室目录…</template>
        <template v-else-if="state.failed"
          >科室目录暂时无法加载，当前仅显示示意位置。
          <button class="line-link" @click="load">重试</button>
        </template>
        <template v-else>
          共 {{ items.length }} 个位置 ·
          {{
            user.isGuest
              ? '当前为示意院区，登录后可查看登记的科室位置。'
              : '标有「示意」的地点仅供参观，实际位置以医院公示为准。'
          }}
        </template>
      </p>
      <div v-if="!items.length" class="no-items">
        <h2>没有找到对应位置</h2>
        <p>换个关键词，或切换到全部楼栋再试试。</p>
        <button class="line-link" @click="reset">查看全部位置 <Icon name="ArrowRight" /></button>
      </div>
      <div v-else class="entries">
        <article v-for="item in items" :key="item.id">
          <div class="description">
            <h2>{{ item.name }}</h2>
            <p><Icon name="MapPin" size="16" />{{ addressOf(item) }}</p>
          </div>
          <div class="links">
            <button class="line-link" @click="locate(item)" :aria-label="'查看' + item.name + '的 3D 位置'">
              3D 位置 <Icon name="ArrowUpRight" size="16" />
            </button>
            <button
              v-if="canConsult(item) && !state.loading"
              class="line-link"
              @click="book(item.name)"
              :aria-label="item.name + '预约挂号'"
            >
              预约挂号 <Icon name="MoveRight" size="16" />
            </button>
          </div>
        </article>
      </div>
    </div>
  </section>
</template>
<style scoped>
.locations {
  min-height: calc(100svh - var(--mast));
  padding-bottom: 112px;
}
.index-heading,
.controls,
.entries article,
.wings,
label,
.description p,
.links {
  display: flex;
  align-items: center;
}
.index-heading,
.controls,
.entries article {
  justify-content: space-between;
  gap: 20px;
}
.index-heading {
  margin-bottom: 37px;
}
.index-heading .display {
  font-size: clamp(36px, 4.15vw, 74px);
}
label {
  gap: 17px;
  border-bottom: 1px solid var(--navy);
  flex: 0 1 46%;
  min-height: 54px;
}
label input {
  border: 0;
  background: transparent;
  min-width: 0;
  flex: 1;
  font-size: clamp(16px, 1.33vw, 23px);
  height: 50px;
  outline: none;
}
label input[type='search']:focus-visible {
  outline: none;
}
label:focus-within {
  border-color: var(--bronze);
  box-shadow: 0 1px 0 var(--bronze);
}
label input::placeholder {
  font-weight: 320;
  color: var(--muted);
}
.wings {
  border: 1px solid color-mix(in srgb, var(--ink) 35%, transparent);
  border-radius: 50px;
  padding: 4px;
}
.wings button {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0 24px;
  min-height: 40px;
  letter-spacing: 0.07em;
  font-size: 15px;
  border-radius: 48px;
  transition: all 0.22s;
}
.wings button[aria-pressed='true'] {
  background: var(--navy);
  color: var(--ivory);
}
.fine {
  margin: 24px 0;
  min-height: 24px;
  color: var(--muted);
}
.entries {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 6.2%;
  animation: visit-arrive 0.48s var(--ease) both;
}
.entries article {
  border-top: 1px solid color-mix(in srgb, var(--ink) 28%, transparent);
  padding: 26px 0;
  gap: 12px;
}
.entries h2 {
  font-size: clamp(18px, 1.44vw, 28px);
  letter-spacing: 0.06em;
  font-weight: 480;
}
.description {
  min-width: 0;
  overflow-wrap: anywhere;
}
.description p {
  font-size: 15px;
  gap: 7px;
  margin-top: 8px;
  color: var(--ink-2);
  font-weight: 360;
}

.links {
  gap: 13px 22px;
  flex-wrap: wrap;
  justify-content: flex-end;
  flex: none;
}
.links .line-link {
  font-size: 14px;
  letter-spacing: 0.035em;
  gap: 4px;
}
.no-items {
  text-align: center;
  border-top: 1px solid color-mix(in srgb, var(--navy) 27%, transparent);
  padding: clamp(66px, 12vh, 180px) 0 22px;
}
.no-items h2 {
  font-size: clamp(24px, 2.2vw, 39px);
  letter-spacing: 0.08em;
  font-weight: 380;
}
.no-items p {
  font-size: 16px;
  letter-spacing: 0.03em;
  line-height: 1.8;
  color: var(--ink-2);
  margin: 15px 0 21px;
  font-weight: 330;
}
@media (max-width: 1030px) {
  .entries {
    grid-template-columns: 100%;
  }
}
@media (max-width: 820px) {
  .index-heading .display {
    font-size: 32px;
  }
  .controls {
    display: grid;
    gap: 22px;
  }
  .wings {
    justify-self: start;
  }
  .wings button {
    font-size: 14px;
    padding: 0 18px;
    min-height: 36px;
  }
  .index-heading {
    margin-bottom: 22px;
  }
  .links {
    gap: 8px 15px;
  }
  .links .line-link {
    font-size: 13px;
  }
  .entries article {
    padding: 20px 0;
  }
  .entries h2 {
    font-size: 18px;
  }
  .description p {
    font-size: 13px;
  }
  .locations {
    padding-bottom: 68px;
  }
}
@media (max-width: 460px) {
  .links {
    flex-direction: column;
    align-items: flex-end;
    gap: 0;
  }
  .entries article {
    min-height: 102px;
    padding: 17px 0;
  }
  .index-heading {
    gap: 10px;
  }
  .index-heading .line-link {
    font-size: 13px;
    letter-spacing: 0.04em;
  }
}
</style>
