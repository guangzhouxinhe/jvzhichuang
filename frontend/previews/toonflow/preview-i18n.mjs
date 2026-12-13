export const markMessages = (value) => value;
export const translate = (value) => typeof value === 'string' ? value : value?.id ?? '';
export const t = (parts, ...values) => String.raw({ raw: parts }, ...values);
