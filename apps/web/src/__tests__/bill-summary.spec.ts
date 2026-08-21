import { describe, it, expect } from 'vitest'
import {
  BILL_STATUS_TEXT,
  BILL_STATUS_TAG,
  FEE_TYPE_TEXT,
  formatMoney,
  formatPeriod,
  placeholder,
} from '../admin/customerservice/components/billSummary'

describe('billSummary', () => {
  describe('BILL_STATUS_TEXT', () => {
    it('should have all 5 bill statuses', () => {
      expect(Object.keys(BILL_STATUS_TEXT)).toEqual(
        expect.arrayContaining(['DRAFT_PREVIEW', 'CONFIRMED_UNPAID', 'PARTIALLY_PAID', 'PAID', 'CANCELLED'])
      )
      expect(Object.keys(BILL_STATUS_TEXT)).toHaveLength(5)
    })

    it('should have correct Chinese text for each status', () => {
      expect(BILL_STATUS_TEXT.DRAFT_PREVIEW).toBe('草稿预览')
      expect(BILL_STATUS_TEXT.CONFIRMED_UNPAID).toBe('未缴')
      expect(BILL_STATUS_TEXT.PARTIALLY_PAID).toBe('部分缴纳')
      expect(BILL_STATUS_TEXT.PAID).toBe('已缴')
      expect(BILL_STATUS_TEXT.CANCELLED).toBe('已取消')
    })
  })

  describe('BILL_STATUS_TAG', () => {
    it('should have all 5 bill statuses', () => {
      expect(Object.keys(BILL_STATUS_TAG)).toEqual(
        expect.arrayContaining(['DRAFT_PREVIEW', 'CONFIRMED_UNPAID', 'PARTIALLY_PAID', 'PAID', 'CANCELLED'])
      )
      expect(Object.keys(BILL_STATUS_TAG)).toHaveLength(5)
    })

    it('should have valid tag types', () => {
      const validTypes = ['info', 'warning', 'primary', 'success']
      Object.values(BILL_STATUS_TAG).forEach((type) => {
        expect(validTypes).toContain(type)
      })
    })
  })

  describe('FEE_TYPE_TEXT', () => {
    it('should have all 2 fee types', () => {
      expect(Object.keys(FEE_TYPE_TEXT)).toEqual(
        expect.arrayContaining(['PROPERTY_FEE', 'PARKING_FEE'])
      )
      expect(Object.keys(FEE_TYPE_TEXT)).toHaveLength(2)
    })

    it('should have correct Chinese text for each fee type', () => {
      expect(FEE_TYPE_TEXT.PROPERTY_FEE).toBe('物业费')
      expect(FEE_TYPE_TEXT.PARKING_FEE).toBe('停车费')
    })
  })

  describe('formatMoney', () => {
    it('should return the same string for valid money', () => {
      expect(formatMoney('128.50')).toBe('128.50')
      expect(formatMoney('100')).toBe('100')
      expect(formatMoney('0')).toBe('0')
      expect(formatMoney('0.01')).toBe('0.01')
    })

    it('should return "—" for null or undefined', () => {
      expect(formatMoney(null)).toBe('—')
      expect(formatMoney(undefined)).toBe('—')
      expect(formatMoney('')).toBe('—')
    })
  })

  describe('formatPeriod', () => {
    it('should format period with start and end', () => {
      expect(formatPeriod('2026-01-01', '2026-01-31')).toBe('2026-01-01 ~ 2026-01-31')
    })

    it('should return only start when end is missing', () => {
      expect(formatPeriod('2026-01-01', null)).toBe('2026-01-01')
      expect(formatPeriod('2026-01-01', undefined)).toBe('2026-01-01')
    })

    it('should return only end when start is missing', () => {
      expect(formatPeriod(null, '2026-01-31')).toBe('2026-01-31')
      expect(formatPeriod(undefined, '2026-01-31')).toBe('2026-01-31')
    })

    it('should return "—" when both are missing', () => {
      expect(formatPeriod(null, null)).toBe('—')
      expect(formatPeriod(undefined, undefined)).toBe('—')
      expect(formatPeriod(null, undefined)).toBe('—')
    })
  })

  describe('placeholder', () => {
    it('should return "—" for paymentPromise and disputeStatus', () => {
      expect(placeholder()).toBe('—')
    })
  })
})
