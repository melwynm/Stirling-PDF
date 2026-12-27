import { describe, expect, it } from 'vitest';
import {
  buildCreatePortfolioFormData,
  nameCreatedPortfolio,
} from '@app/hooks/tools/createPortfolio/useCreatePortfolioOperation';

describe('create portfolio operation', () => {
  it('sends every file and leaves an empty title to the server', () => {
    const files = [new File(['a'], 'a.txt'), new File(['b'], 'b.pdf')];

    const formData = buildCreatePortfolioFormData({ coverTitle: '  ' }, files);

    expect(formData.getAll('files')).toHaveLength(2);
    expect(formData.has('coverTitle')).toBe(false);
  });

  it('names the result as a PDF whatever the first file is', async () => {
    const [result] = await nameCreatedPortfolio(new Blob(['x']), [new File(['a'], 'Data.csv')]);

    expect(result.name).toBe('portfolio_Data.pdf');
    expect(result.type).toBe('application/pdf');
  });
});
