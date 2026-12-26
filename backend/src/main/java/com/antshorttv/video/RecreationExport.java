package com.antshorttv.video;

import com.antshorttv.common.*;
import com.antshorttv.storage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class RecreationExport {
    private final JdbcTemplate db;
    private final ObjectStorageService storage;
    private final ObjectStorageKeyFactory keys;
    private final String ffmpeg;
    private final VideoTailClipProcessor processor;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Semaphore slot=new Semaphore(1);

    RecreationExport(JdbcTemplate db,ObjectStorageService storage,ObjectStorageKeyFactory keys,ObjectMapper json,
        @Value("${ai.video-continuation.ffmpeg:ffmpeg}") String ffmpeg,
        @Value("${ai.video-continuation.ffprobe:ffprobe}") String ffprobe) {
        this.db=db; this.storage=storage; this.keys=keys; this.ffmpeg=ffmpeg;
        processor=new VideoTailClipProcessor(ffmpeg,ffprobe,Duration.ofMinutes(4),json);
    }
    @jakarta.annotation.PreDestroy void stop(){worker.shutdownNow();}

    static List<String> sources(JdbcTemplate db,long tenant,long project,long id) {
        var paths=db.queryForList("""
            select (select r.storage_path from ai_video_result r join ai_video_task v on v.id=r.task_id
              where r.tenant_id=s.tenant_id and r.project_id=s.project_id and r.storyboard_id=s.storyboard_id
              and r.task_id=s.video_task_id and r.status='ACTIVE' and v.deleted_at is null and v.status='SUCCEEDED'
              order by r.id desc limit 1)
            from viral_recreation_shot s where s.tenant_id=? and s.project_id=? and s.task_id=? order by s.shot_no
            """,String.class,tenant,project,id);
        if(paths.isEmpty() || paths.stream().anyMatch(key->key==null || !key.startsWith("materials/"+tenant+"/"+project+"/videos/")))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"请先完成全部镜头生成。");
        return paths;
    }

    @Scheduled(fixedDelay=5000)
    void poll() {
        if(!slot.tryAcquire()) return;
        worker.execute(()->{
            try {
                db.update("""
                    update viral_recreation_task set export_status='FAILED',export_error='合成超时，请重试'
                    where export_status='RUNNING' and export_updated_at<?
                    """,LocalDateTime.now().minusMinutes(45));
                var pending=db.queryForList("""
                    select id,tenant_id,project_id,export_token from viral_recreation_task
                    where export_status='PENDING' order by export_updated_at limit 1
                    """);
                if(pending.isEmpty())return;
                var job=pending.get(0);
                long id=(long)job.get("id");
                String token=(String)job.get("export_token");
                if(db.update("""
                    update viral_recreation_task set export_status='RUNNING',export_updated_at=current_timestamp
                    where id=? and export_token=? and export_status='PENDING'
                    """,id,token)!=1)return;
                try {
                    String key=render((long)job.get("tenant_id"),(long)job.get("project_id"),id,token);
                    db.update("""
                        update viral_recreation_task set export_key=?,export_status='SUCCEEDED'
                        where id=? and export_token=? and export_status='RUNNING'
                        """,key,id,token);
                } catch(Exception error) {
                    org.slf4j.LoggerFactory.getLogger(getClass()).warn("Recreation export failed: {}",id,error);
                    db.update("""
                        update viral_recreation_task set export_error='合成失败，请检查镜头或重新导出',export_status='FAILED'
                        where id=? and export_token=? and export_status='RUNNING'
                        """,id,token);
                }
            } finally {slot.release();}
        });
    }

    private String render(long tenant,long project,long id,String token) throws Exception {
        var paths=sources(db,tenant,project,id);
        Path dir=Files.createTempDirectory("antv-recreation-");
        try {
            int index=0;
            long budget=1024L*1024*1024;
            for(String key:paths) {
                long bytes=storage.metadata(key).size();
                if(bytes<=0 || bytes>budget) throw new IOException("Export exceeds input limit");
                budget-=bytes;
                try(var input=storage.resource(key).getInputStream();var out=Files.newOutputStream(dir.resolve(index+++".mp4"))) {
                    byte[] buffer=new byte[65536];
                    int n;
                    while((n=input.read(buffer))!=-1) {
                        if((bytes-=n)<0)throw new IOException("Video grew during download");
                        out.write(buffer,0,n);
                    }
                    if(bytes!=0)throw new IOException("Incomplete video");
                }
            }
            Path output=merge(dir,index);
            String target=keys.projectOriginal(tenant,project,"recreations",id,token,LocalDate.now(),"mp4");
            storage.uploadFile(target,output,"video/mp4");
            if(storage.metadata(target).size()!=Files.size(output))throw new IOException("Export verification failed");
            return target;
        } finally {
            try(var files=Files.list(dir)){for(var file:files.toList())Files.deleteIfExists(file);}
            Files.deleteIfExists(dir);
        }
    }

    Path merge(Path dir,int count) throws Exception {
        var lines=new StringBuilder();
        double expected=0;
        int width=0,height=0;
        for(int i=0;i<count;i++) {
            Path input=dir.resolve(i+".mp4");
            var info=processor.probe(input);
            if(i==0){width=info.width();height=info.height();}
            if(info.durationSeconds().doubleValue()>31)throw new IOException("Invalid shot length");
            expected+=info.durationSeconds().doubleValue();
            var command=new ArrayList<>(List.of(ffmpeg,"-v","error","-nostdin","-xerror","-protocol_whitelist","file",
                "-threads","1","-i",input.toString()));
            if(!info.hasAudio())command.addAll(List.of("-f","lavfi","-i","anullsrc=r=48000:cl=stereo"));
            command.addAll(List.of("-map","0:v:0","-map",info.hasAudio()?"0:a:0":"1:a:0","-vf",
                "scale="+width+":"+height+":force_original_aspect_ratio=decrease:force_divisible_by=2,pad="+width+":"+height+":(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30",
                "-c:v","libx264","-threads","2","-pix_fmt","yuv420p","-preset","veryfast","-crf","18",
                "-af","apad","-ar","48000","-ac","2","-c:a","aac","-t",info.durationSeconds().toPlainString(),
                dir.resolve("clip"+i+".mp4").toString()));
            processor.run(command);
            lines.append("file clip").append(i).append(".mp4\n");
        }
        Path list=Files.writeString(dir.resolve("clips.txt"),lines);
        Path out=dir.resolve("result.mp4");
        processor.run(List.of(ffmpeg,"-v","error","-nostdin","-xerror","-protocol_whitelist","file","-f","concat",
            "-safe","1","-i",list.toString(),"-c:v","copy","-c:a","aac","-af","aresample=async=1:first_pts=0",
            "-movflags","+faststart",out.toString()));
        var result=processor.probe(out);
        if(!result.hasAudio()||Math.abs(result.durationSeconds().doubleValue()-expected)>0.1+count*0.05)
            throw new IOException("Export duration mismatch");
        return out;
    }
}
