import { fireEvent, render, screen } from '@testing-library/react';
import { MantineProvider } from '@mantine/core';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { SigningFieldPageOverlay } from '@app/components/viewer/SigningFieldPageOverlay';
import { SIGNING_FIELD_DRAG_TYPE } from '@app/contexts/SigningFieldAuthoringContext';
import type { SigningField, SigningRecipient } from '@app/types/signing';

const mocks = vi.hoisted(() => ({
  addField: vi.fn(),
  updateField: vi.fn(),
  removeField: vi.fn(),
  fields: [] as SigningField[],
  recipients: [{
    id: 'recipient-1',
    name: 'Ada Lovelace',
    email: 'ada@example.com',
    role: 'signer',
    signingOrder: 1,
    authenticationMethod: 'emailLink',
  }] as SigningRecipient[],
}));

vi.mock('@app/contexts/SigningFieldAuthoringContext', async importOriginal => {
  const actual = await importOriginal<typeof import('@app/contexts/SigningFieldAuthoringContext')>();
  return {
    ...actual,
    useSigningFieldAuthoring: () => ({
      active: true,
      fields: mocks.fields,
      recipients: mocks.recipients,
      selectedRecipientId: 'recipient-1',
      placementType: null,
      addField: mocks.addField,
      updateField: mocks.updateField,
      removeField: mocks.removeField,
    }),
  };
});

describe('SigningFieldPageOverlay', () => {
  beforeEach(() => {
    mocks.fields = [];
    mocks.addField.mockReset();
    mocks.updateField.mockReset();
    mocks.removeField.mockReset();
  });

  it('creates normalized recipient-aware fields from a drop', () => {
    render(
      <MantineProvider>
        <SigningFieldPageOverlay pageIndex={2} pageWidth={1000} pageHeight={800} />
      </MantineProvider>,
    );
    const canvas = screen.getByLabelText('requestSignatures.fieldCanvas');
    vi.spyOn(canvas, 'getBoundingClientRect').mockReturnValue({
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      right: 1000,
      bottom: 800,
      width: 1000,
      height: 800,
      toJSON: () => ({}),
    });

    const dropEvent = new Event('drop', { bubbles: true, cancelable: true });
    Object.defineProperties(dropEvent, {
      clientX: { value: 500 },
      clientY: { value: 400 },
      dataTransfer: {
        value: {
          types: [SIGNING_FIELD_DRAG_TYPE],
          getData: () => JSON.stringify({ type: 'signature', recipientId: 'recipient-1' }),
        },
      },
    });
    fireEvent(canvas, dropEvent);

    expect(mocks.addField).toHaveBeenCalledWith(expect.objectContaining({
      recipientId: 'recipient-1',
      type: 'signature',
      pageIndex: 2,
      bounds: expect.objectContaining({ x: 0.36, y: 0.45, width: 0.28, height: 0.1 }),
    }));
  });

  // The page is 600x800 before rotation. Dropping at 25% across and 40% down the screen must
  // store the matching spot of the unrotated page, whatever turned the page.
  it.each([
    { pageRotation: 1, viewRotation: 0, bounds: { x: 0.35, y: 0.61, width: 0.1, height: 0.28 } },
    { pageRotation: 2, viewRotation: 0, bounds: { x: 0.61, y: 0.55, width: 0.28, height: 0.1 } },
    { pageRotation: 3, viewRotation: 0, bounds: { x: 0.55, y: 0.11, width: 0.1, height: 0.28 } },
    { pageRotation: 0, viewRotation: 1, bounds: { x: 0.26, y: 0.7, width: 0.28, height: 0.1 } },
  ])('stores unrotated bounds for page rotation $pageRotation and view rotation $viewRotation', ({
    pageRotation,
    viewRotation,
    bounds,
  }) => {
    render(
      <MantineProvider>
        <SigningFieldPageOverlay
          pageIndex={0}
          pageWidth={600}
          pageHeight={800}
          pageRotation={pageRotation}
          viewRotation={viewRotation}
        />
      </MantineProvider>,
    );
    const canvas = screen.getByLabelText('requestSignatures.fieldCanvas');
    const sideways = (pageRotation + viewRotation) % 2 === 1;
    const width = sideways ? 800 : 600;
    const height = sideways ? 600 : 800;
    expect(canvas.style.width).toBe(`${width}px`);
    vi.spyOn(canvas, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 0, width, height));
    const dropEvent = new Event('drop', { bubbles: true, cancelable: true });
    Object.defineProperties(dropEvent, {
      clientX: { value: width * 0.25 },
      clientY: { value: height * 0.4 },
      dataTransfer: {
        value: {
          types: [SIGNING_FIELD_DRAG_TYPE],
          getData: () => JSON.stringify({ type: 'signature', recipientId: 'recipient-1' }),
        },
      },
    });
    fireEvent(canvas, dropEvent);

    const stored = mocks.addField.mock.calls[0][0].bounds;
    expect(stored.x).toBeCloseTo(bounds.x);
    expect(stored.y).toBeCloseTo(bounds.y);
    expect(stored.width).toBeCloseTo(bounds.width);
    expect(stored.height).toBeCloseTo(bounds.height);
  });

  it('removes a focused field with the Delete key', () => {
    mocks.fields = [{
      id: 'field-1',
      recipientId: 'recipient-1',
      name: 'signature-1',
      label: 'Signature',
      type: 'signature',
      pageIndex: 0,
      bounds: { x: 0.1, y: 0.1, width: 0.3, height: 0.1 },
      required: true,
      readOnly: false,
      options: [],
    }];

    render(
      <MantineProvider>
        <SigningFieldPageOverlay pageIndex={0} pageWidth={1000} pageHeight={800} />
      </MantineProvider>,
    );
    fireEvent.keyDown(screen.getByRole('group', { name: 'Signature, Ada Lovelace' }), {
      key: 'Delete',
    });

    expect(mocks.removeField).toHaveBeenCalledWith('field-1');
  });
});
