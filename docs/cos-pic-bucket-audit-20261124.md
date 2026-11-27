# COS 图片处理绑定检查（2026-11-24）

使用当前CVM角色临时凭据，只读调用SDK，无生图、无修改桶。

- get_bucket_location(jvzhichuang-1300885142) 成功：ap-guangzhou，地区匹配。
- ci_get_media_pic_queue(Bucket=目标桶)：HTTP400，PicBucketUnBinded，Pic processing service is not activated, please come to the Console to open the service。
- ci_get_pic_bucket(Regions=ap-guangzhou,BucketNames=目标桶)：HTTP401 AccessDenied，缺少 ci:DescribePicProcessBucket 权限。
- 项目CloudInfiniteProcessingService实际调用cos.createPicProcessJob，tag=PicProcess，属于图片异步处理。

结论：不能把账号开通数据万象/基础图片处理等同于目标桶已绑定图片异步处理。需在控制台核对目标桶图片异步处理开通和队列状态。角色查询开通状态权限也缺失，是独立问题；增加查询权限不保证自动修复未绑定。未读取云控制台，不能断言用户此前开通的是哪个子功能。未修改角色策略或服务开通状态。
