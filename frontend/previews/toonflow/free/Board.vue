<script setup>
import {ref,computed,watch,nextTick} from 'vue'
import {VueFlow,Handle,Position} from '@vue-flow/core'
import {Background} from '@vue-flow/background'
import {IconPhoto,IconVideo,IconPlus,IconTrash,IconEdit,IconFocus2,IconMinus,IconLock} from '@tabler/icons-vue'
import MediaNodeShell from '../vendor/canvas/MediaNodeShell.vue'
import {defaultEdgeOptions} from '../vendor/canvas/connection.mjs'
const props=defineProps(['photos','clip','storageKey'])
const key=props.storageKey || 'free-preview-boards-v1'
function node(video,x,y,index=0){
  return {id:crypto.randomUUID(),type:'media',position:{x,y},data:{video,index,text:''}}
}
const first=node(false,0,0),second=node(false,0,290,1),third=node(true,460,145)
const boards=ref(JSON.parse(localStorage.getItem(key))||(props.storageKey?[{name:'未命名画布',nodes:[],edges:[]}]:[{
  name:'暮色街景',nodes:[first,second,third],edges:[first,second].map(n=>({id:n.id,source:n.id,target:third.id}))
}]))
const selected=ref(Number(localStorage.getItem(key+'-index'))||0),flow=ref()
const board=computed(()=>boards.value[selected.value]||boards.value[0])
watch(boards,()=>localStorage.setItem(key,JSON.stringify(boards.value)),{deep:true})
watch(selected,i=>localStorage.setItem(key+'-index',i))
function create(){
  const name=prompt('新建画布','未命名画布 '+(boards.value.length+1))?.trim()
  if(name){boards.value.push({name,nodes:[],edges:[]});selected.value=boards.value.length-1}
}
function remove(){
  if(!confirm(`删除画布「${board.value.name}」？`))return
  boards.value.splice(selected.value,1)
  selected.value=0
  if(!boards.value.length)boards.value.push({name:'未命名画布',nodes:[],edges:[]})
}
function add(video){
  const n=board.value.nodes.length
  board.value.nodes.push(node(video,n%3*380,Math.ceil(n/3)*290,n%(props.photos?.length||1)))
  nextTick(()=>requestAnimationFrame(()=>flow.value.fitView({maxZoom:1})))
}
</script>
<template>
  <div class="board">
    <div class="row bar">
      <IconLock/><select aria-label="我的画布" v-model="selected"><option v-for="(b,i) in boards" :value="i">{{b.name}}</option></select>
      <button title="重命名" @click="board.name=prompt('重命名画布',board.name)?.trim()||board.name"><IconEdit/></button>
      <button title="删除画布" @click="remove"><IconTrash/></button>
      <button @click="create"><IconPlus/>新建画布</button><small class="end">仅自己可见 · 本地保存</small>
    </div>
    <VueFlow ref="flow" :key="selected" v-model:nodes="board.nodes" v-model:edges="board.edges" fit-view-on-init
      :default-edge-options="{...defaultEdgeOptions,selectable:true}" @connect="flow.addEdges([$event])">
      <Background pattern-color="#46545e" :gap="22"/>
      <template #node-media="{data,id,selected:focused}">
        <MediaNodeShell :label="data.video?'视频生成':'图片生成'" :icon="data.video?IconVideo:IconPhoto" :focused="focused" can-delete @delete="flow.removeNodes([id])">
          <video v-if="data.video && clip" class="nodrag" controls muted :src="clip"/>
          <img v-else-if="photos" :src="photos[data.index]" @dblclick="data.index=(data.index+1)%photos.length">
          <input class="nodrag" v-model="data.text" placeholder="输入创意描述…" maxlength="5000">
          <template #handles><Handle type="target" :position="Position.Left"/><Handle type="source" :position="Position.Right"/></template>
        </MediaNodeShell>
      </template>
    </VueFlow>
    <div class="row dock"><button @click="add(false)"><IconPhoto/>图片</button><button @click="add(true)"><IconVideo/>视频</button>
      <button title="缩小" @click="flow.zoomOut()"><IconMinus/></button><button title="放大" @click="flow.zoomIn()"><IconPlus/></button><button title="适应窗口" @click="flow.fitView()"><IconFocus2/></button>
    </div>
  </div>
</template>
