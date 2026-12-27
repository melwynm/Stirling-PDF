/** Listed in a tool's supportedFormats when it takes files of every type. */
export const ANY_FILE_FORMAT = '*';

export const isFormatSupported = (supportedFormats: string[], extension: string | null | undefined): boolean =>
  supportedFormats.includes(ANY_FILE_FORMAT) || (!!extension && supportedFormats.includes(extension));
