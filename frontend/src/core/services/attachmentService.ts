import apiClient from '@app/services/apiClient';

export interface AttachmentInfo {
  filename: string;
  size?: number;
  contentType?: string;
}

const toFormData = (file: File): FormData => {
  const formData = new FormData();
  formData.append('fileInput', file);
  return formData;
};

/** List the files embedded in a PDF. */
export async function listAttachments(file: File): Promise<AttachmentInfo[]> {
  const response = await apiClient.post<AttachmentInfo[]>(
    '/api/v1/misc/list-attachments',
    toFormData(file),
    { suppressErrorToast: true }
  );
  return response.data ?? [];
}

/** Get every file embedded in a PDF, as one ZIP. */
export async function extractAllAttachments(file: File): Promise<Blob> {
  const response = await apiClient.post<Blob>(
    '/api/v1/misc/extract-attachments',
    toFormData(file),
    { responseType: 'blob', suppressErrorToast: true }
  );
  return response.data;
}

/** Get one file embedded in a PDF. */
export async function extractSingleAttachment(file: File, attachmentName: string): Promise<Blob> {
  const formData = toFormData(file);
  formData.append('attachmentName', attachmentName);
  const response = await apiClient.post<Blob>(
    '/api/v1/misc/extract-single-attachment',
    formData,
    { responseType: 'blob', suppressErrorToast: true }
  );
  return response.data;
}
