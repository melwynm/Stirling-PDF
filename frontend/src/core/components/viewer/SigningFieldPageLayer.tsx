import { useDocumentState } from '@embedpdf/core/react';
import { SigningFieldPageOverlay } from '@app/components/viewer/SigningFieldPageOverlay';

interface SigningFieldPageLayerProps {
  documentId: string;
  pageIndex: number;
  pageWidth: number;
  pageHeight: number;
}

/** Supplies the signing field overlay with the rotation of the page it covers. */
export const SigningFieldPageLayer = ({ documentId, pageIndex, ...size }: SigningFieldPageLayerProps) => {
  const documentState = useDocumentState(documentId);
  return (
    <SigningFieldPageOverlay
      pageIndex={pageIndex}
      pageRotation={documentState?.document?.pages[pageIndex]?.rotation ?? 0}
      viewRotation={documentState?.rotation ?? 0}
      {...size}
    />
  );
};
