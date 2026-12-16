-- Legacy PREPARED rows may already have reached COS.
UPDATE async_image_copy_evidence SET status = 'SENDING' WHERE status = 'PREPARED';
