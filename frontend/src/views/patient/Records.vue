<script setup>
import { useChatStore } from '../../stores/chat'
import { useUserStore } from '../../stores/user'
import SideRail from '../../components/patient/SideRail.vue'
import TitleReveal from '../../components/patient/visit/TitleReveal.vue'
import { Icon } from '../../components/patient/visit/Icon'
import { useVisit } from '../../components/patient/visit/portal'

const chat = useChatStore()
const user = useUserStore()
const { state, openRecord, book } = useVisit()
function consult() {
  chat.reset()
  state.draft = state.incoming = state.record = null
  book()
}
function archive({ session, archived }) {
  if (archived && chat.sessionId === session.id) chat.reset()
}
</script>
<template>
  <section class="paper records">
    <div class="wrap">
      <div class="site-ui">
        <div class="crumb"><RouterLink to="/">首页</RouterLink><i>/</i>就诊记录</div>
        <div class="records-title">
          <TitleReveal :rows="['就诊记录']" />
          <button class="line-link" @click="consult">新的咨询 <Icon name="MoveRight" /></button>
        </div>
      </div>
      <SideRail
        standalone
        :nickname="user.nickname"
        :is-guest="user.isGuest"
        :active-session-id="chat.sessionId"
        @select="openRecord"
        @archive-change="archive"
      />
    </div>
  </section>
</template>
<style scoped>
.records {
  min-height: calc(100svh - var(--mast));
  padding-bottom: 80px;
}
.records .wrap {
  max-width: 1090px;
}
.records-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: clamp(26px, 3.8vh, 54px);
}
.records-title .display {
  font-size: clamp(30px, 4.15vw, 74px);
}
</style>
